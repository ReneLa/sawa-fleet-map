package expo.modules.sawafleetmap

import android.animation.ValueAnimator
import android.animation.AnimatorSet
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.util.Log
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import expo.modules.sawafleetmap.models.Vehicle
import expo.modules.sawafleetmap.models.VehicleStatus
import kotlinx.coroutines.*
import kotlin.math.*

/**
 * Enhanced Movement Manager - Native Android Implementation
 * Handles smooth vehicle movement with heading animation, smart trail management
 * and continuous updates even for selected vehicles
 */
class EnhancedMovementManager(
    private val googleMap: GoogleMap,
    private val smartTrailManager: SmartTrailManager,
    private val clusterManager: NativeClusterManager? = null
) {
    companion object {
        private const val TAG = "EnhancedMovementManager"
        private const val MAX_CONCURRENT_ANIMATIONS = 8
        private const val HEADING_ANIMATION_DURATION = 800L // 800ms for smooth heading turn
        private const val MOVEMENT_ANIMATION_DURATION = 4000L // 4 seconds for position movement
        private const val SMOOTH_FRAME_RATE = 16L // ~60fps
        private const val CLUSTER_ZOOM_MAX = 11.0f
        private const val INDIVIDUAL_ZOOM_MIN = 11.0f
        private const val DETAILED_ZOOM_MIN = 14.0f
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val activeAnimations = mutableMapOf<String, AnimationState>()
    private val vehicleMarkers = mutableMapOf<String, Marker>()
    private val vehicleStatuses = mutableMapOf<String, VehicleStatus>() // Track vehicle statuses
    private val headingAnimators = mutableMapOf<String, ValueAnimator>()
    private val movementAnimators = mutableMapOf<String, ValueAnimator>()
    private var currentZoomTier: ZoomTier = ZoomTier.CLUSTERS
    private var selectedVehicleId: String? = null

    enum class ZoomTier {
        CLUSTERS, INDIVIDUAL, DETAILED
    }

    data class AnimationState(
        val vehicleId: String,
        var isAnimating: Boolean = false,
        var currentPosition: LatLng,
        var targetPosition: LatLng,
        var currentHeading: Float = 0f,
        var targetHeading: Float = 0f,
        var headingAnimationProgress: Float = 0f,
        var movementAnimationProgress: Float = 0f,
        var predictedPath: List<LatLng> = emptyList(),
        var lastUpdateTime: Long = System.currentTimeMillis()
    )

    /**
     * Register a vehicle marker for movement management
     */
    fun registerVehicle(vehicle: Vehicle, marker: Marker) {
        vehicleMarkers[vehicle.id] = marker
        vehicleStatuses[vehicle.id] = vehicle.status // Track initial status
        
        val currentPos = LatLng(vehicle.latitude, vehicle.longitude)
        activeAnimations[vehicle.id] = AnimationState(
            vehicleId = vehicle.id,
            currentPosition = currentPos,
            targetPosition = currentPos,
            currentHeading = vehicle.heading,
            targetHeading = vehicle.heading
        )
        
        Log.d(TAG, "Registered vehicle ${vehicle.id} for enhanced movement with status ${vehicle.status}")
    }

    /**
     * Update vehicle data and handle movement animation
     * This works for ALL vehicles including selected ones
     */
    fun updateVehicle(vehicle: Vehicle, forceUpdate: Boolean = false) {
        // Check if vehicle is registered
        val marker = vehicleMarkers[vehicle.id] ?: return
        activeAnimations[vehicle.id] ?: return
        
        // Check for status change and update marker icon if needed
        val previousStatus = vehicleStatuses[vehicle.id]
        if (previousStatus != vehicle.status) {
            vehicleStatuses[vehicle.id] = vehicle.status
            updateMarkerIcon(vehicle, marker)
            Log.d(TAG, "🎨 Status changed for ${vehicle.id}: $previousStatus → ${vehicle.status}")
        }
        
        // Parse trail coordinates
        val newTrailCoords = parseTrailCoordinates(vehicle)
        if (newTrailCoords.isEmpty()) return
        
        // Add to smart trail manager
        val trailResult = smartTrailManager.addTrailData(
            vehicleId = vehicle.id,
            newTrail = newTrailCoords,
            vehicleSpeed = vehicle.speed,
            vehicleHeading = vehicle.heading
        )
        
        // Update trail polyline if vehicle is selected
        if (vehicle.id == selectedVehicleId) {
            // If there's no existing polyline, draw one; otherwise update it
            if (smartTrailManager.getTrailData(vehicle.id)?.rounds?.isNotEmpty() == true) {
                smartTrailManager.drawTrailPolyline(vehicle.id, true)
            }
        }
        
        // Only animate if there's significant movement or forced update
        if (!trailResult.hasNewData && !forceUpdate) {
            Log.d(TAG, "No significant movement for ${vehicle.id}, skipping animation")
            return
        }
        
        // Check if vehicle should be animated based on zoom tier
        if (!shouldAnimateVehicle()) {
            Log.d(TAG, "Zoom tier doesn't allow animation for ${vehicle.id}")
            return
        }
        
        // Check if vehicle status allows animation (only ACTIVE vehicles should animate)
        if (!shouldAnimateBasedOnStatus(vehicle.status)) {
            Log.d(TAG, "Vehicle status ${vehicle.status} doesn't allow animation for ${vehicle.id}")
            // Still update the marker position to the latest coordinates without animation
            updateMarkerPositionWithoutAnimation(vehicle, newTrailCoords.last())
            return
        }
        
        // QUICK FIX: Reverse trail order since animation is working backwards
        val reversedTrail = newTrailCoords.reversed()
        val newTargetPosition = reversedTrail.last()
        val newTargetHeading = vehicle.heading
        
        // Use trail coordinates as the movement path if we have multiple points
        val actualTrailPath = if (reversedTrail.size > 1) {
            // Use reversed trail and skip first point (current position)
            reversedTrail.drop(1)
        } else {
            trailResult.predictedPath
        }
        
        // Start smooth movement with heading animation first
        startEnhancedMovement(
            vehicleId = vehicle.id,
            targetPosition = newTargetPosition,
            targetHeading = newTargetHeading,
            predictedPath = actualTrailPath,
            movementSignificance = trailResult.movementSignificance
        )
        
        Log.d(TAG, "Updated vehicle ${vehicle.id} - Significance: ${trailResult.movementSignificance}")
    }

    /**
     * Start enhanced movement with heading animation first, then position movement
     */
    private fun startEnhancedMovement(
        vehicleId: String,
        targetPosition: LatLng,
        targetHeading: Float,
        predictedPath: List<LatLng>,
        movementSignificance: SmartTrailManager.MovementSignificance
    ) {
        val marker = vehicleMarkers[vehicleId] ?: return
        val animationState = activeAnimations[vehicleId] ?: return
        
        // Don't start if we're at max concurrent animations (except for selected vehicle)
        if (activeAnimations.count { it.value.isAnimating } >= MAX_CONCURRENT_ANIMATIONS && 
            vehicleId != selectedVehicleId) {
            Log.d(TAG, "Max concurrent animations reached, skipping $vehicleId")
            return
        }
        
        // Stop any existing animations for this vehicle
        stopVehicleAnimation(vehicleId)
        
        // CRITICAL FIX: Sync animation state with actual marker position before starting new animation
        // This prevents backward animation by ensuring we start from the correct current position
        animationState.currentPosition = marker.position
        animationState.currentHeading = marker.rotation
        
        // Update animation state
        animationState.targetPosition = targetPosition
        animationState.targetHeading = targetHeading
        animationState.predictedPath = predictedPath
        animationState.isAnimating = true
        animationState.lastUpdateTime = System.currentTimeMillis()
        
        Log.d(TAG, "🎯 Animation sync for $vehicleId: Current=${marker.position}, Target=$targetPosition")
        
        // Calculate heading difference for smooth rotation
        val headingDifference = calculateShortestRotation(animationState.currentHeading, targetHeading)
        
        // Step 1: Animate heading change first
        if (abs(headingDifference) > 5f) { // Only animate if significant heading change
            animateHeadingChange(vehicleId, headingDifference) { 
                // Step 2: Start position movement after heading is complete
                animatePositionMovement(vehicleId, movementSignificance)
            }
        } else {
            // No significant heading change, start position movement immediately
            animatePositionMovement(vehicleId, movementSignificance)
        }
    }

    /**
     * Animate heading change first (Uber-style)
     */
    private fun animateHeadingChange(vehicleId: String, headingDifference: Float, onComplete: () -> Unit) {
        val marker = vehicleMarkers[vehicleId] ?: return
        val animationState = activeAnimations[vehicleId] ?: return
        
        val headingAnimator = ValueAnimator.ofFloat(0f, 1f)
        headingAnimator.duration = HEADING_ANIMATION_DURATION
        headingAnimator.interpolator = AccelerateDecelerateInterpolator()
        
        val startHeading = animationState.currentHeading
        
        headingAnimator.addUpdateListener { animator ->
            val progress = animator.animatedFraction
            animationState.headingAnimationProgress = progress
            
            // Apply easing for smooth heading change
            val easedProgress = easeInOutCubic(progress)
            val currentHeading = startHeading + (headingDifference * easedProgress)
            
            animationState.currentHeading = normalizeHeading(currentHeading)
            marker.rotation = animationState.currentHeading
        }
        
        headingAnimator.addListener(object : android.animation.Animator.AnimatorListener {
            override fun onAnimationStart(animation: android.animation.Animator) {}
            override fun onAnimationEnd(animation: android.animation.Animator) {
                headingAnimators.remove(vehicleId)
                onComplete()
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                headingAnimators.remove(vehicleId)
            }
            override fun onAnimationRepeat(animation: android.animation.Animator) {}
        })
        
        headingAnimators[vehicleId] = headingAnimator
        headingAnimator.start()
        
        Log.d(TAG, "Started heading animation for $vehicleId: ${headingDifference}°")
    }

    /**
     * Animate position movement (after heading is aligned)
     */
    private fun animatePositionMovement(vehicleId: String, movementSignificance: SmartTrailManager.MovementSignificance) {
        val marker = vehicleMarkers[vehicleId] ?: return
        val animationState = activeAnimations[vehicleId] ?: return
        
        val startPosition = animationState.currentPosition
        val targetPosition = animationState.targetPosition
        val predictedPath = animationState.predictedPath
        
        // Create movement path - ensure it always goes from current position to target
        val movementPath = if (predictedPath.isNotEmpty()) {
            // Use predicted path as intermediate waypoints between current and target
            // Remove any points that might be behind the current position
            val forwardPath = predictedPath.filter { point ->
                val distanceToTarget = calculateDistance(point, targetPosition)
                val currentToTarget = calculateDistance(startPosition, targetPosition)
                distanceToTarget < currentToTarget // Only include points closer to target
            }
            if (forwardPath.isNotEmpty()) {
                listOf(startPosition) + forwardPath.take(6) + listOf(targetPosition)
            } else {
                createSmoothPath(startPosition, targetPosition)
            }
        } else {
            // Create a smooth direct path from current position to target
            createSmoothPath(startPosition, targetPosition)
        }
        
        // Validate path direction - ensure we're moving in the intended direction
        if (movementPath.size >= 2) {
            val pathDirection = calculateBearing(movementPath[0], movementPath.last())
            val headingDifference = abs(calculateShortestRotation(pathDirection, animationState.targetHeading))
            
            // If path direction differs significantly from intended heading, log warning
            if (headingDifference > 90f) {
                Log.w(TAG, "⚠️ Path direction ($pathDirection°) differs from heading (${animationState.targetHeading}°) by ${headingDifference}° for $vehicleId")
            }
        }
        
        // Adjust animation duration based on movement significance
        val duration = when (movementSignificance) {
            SmartTrailManager.MovementSignificance.HIGH -> MOVEMENT_ANIMATION_DURATION
            SmartTrailManager.MovementSignificance.MEDIUM -> MOVEMENT_ANIMATION_DURATION + 1000L
            SmartTrailManager.MovementSignificance.LOW -> MOVEMENT_ANIMATION_DURATION + 2000L
            else -> MOVEMENT_ANIMATION_DURATION
        }
        
        val movementAnimator = ValueAnimator.ofFloat(0f, 1f)
        movementAnimator.duration = duration
        movementAnimator.interpolator = LinearInterpolator()
        
        movementAnimator.addUpdateListener { animator ->
            val progress = animator.animatedFraction
            animationState.movementAnimationProgress = progress
            
            // Calculate current position along the path
            val currentPos = interpolateAlongPath(movementPath, progress)
            animationState.currentPosition = currentPos
            marker.position = currentPos
        }
        
        movementAnimator.addListener(object : android.animation.Animator.AnimatorListener {
            override fun onAnimationStart(animation: android.animation.Animator) {}
            override fun onAnimationEnd(animation: android.animation.Animator) {
                movementAnimators.remove(vehicleId)
                animationState.isAnimating = false
                animationState.currentPosition = animationState.targetPosition
                marker.position = animationState.targetPosition
                
                // Update the cluster manager with the final position if available
                clusterManager?.let { cm ->
                    // Find the vehicle in current markers and update its tag with new coordinates
                    cm.currentMarkers[vehicleId]?.let { vehicleMarker ->
                        (vehicleMarker.tag as? Vehicle)?.let { vehicle ->
                            // Create updated vehicle with new coordinates
                            val updatedVehicle = vehicle.copy(
                                latitude = animationState.targetPosition.latitude,
                                longitude = animationState.targetPosition.longitude
                            )
                            vehicleMarker.tag = updatedVehicle
                            Log.d(TAG, "✅ Updated vehicle $vehicleId coordinates to ${animationState.targetPosition}")
                        }
                    }
                }
                
                Log.d(TAG, "Completed movement animation for $vehicleId at ${animationState.targetPosition}")
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                movementAnimators.remove(vehicleId)
                animationState.isAnimating = false
            }
            override fun onAnimationRepeat(animation: android.animation.Animator) {}
        })
        
        movementAnimators[vehicleId] = movementAnimator
        movementAnimator.start()
        
        Log.d(TAG, "Started position animation for $vehicleId with ${movementPath.size} waypoints")
    }

    /**
     * Handle zoom level changes
     */
    fun onZoomChanged(newZoom: Float) {
        currentZoomTier = when {
            newZoom < INDIVIDUAL_ZOOM_MIN -> ZoomTier.CLUSTERS
            newZoom < DETAILED_ZOOM_MIN -> ZoomTier.INDIVIDUAL
            else -> ZoomTier.DETAILED
        }
        
        Log.d(TAG, "Zoom changed to $newZoom - Tier: $currentZoomTier")
        
        if (currentZoomTier == ZoomTier.CLUSTERS) {
            stopAllAnimations()
        }
    }

    /**
     * Set selected vehicle (this vehicle will always receive updates)
     */
    fun setSelectedVehicle(vehicleId: String?) {
        val previousSelectedVehicleId = selectedVehicleId
        
        // Hide polyline for previously selected vehicle (keep trail data for movement)
        if (previousSelectedVehicleId != null && previousSelectedVehicleId != vehicleId) {
            smartTrailManager.drawTrailPolyline(previousSelectedVehicleId, false)
            Log.d(TAG, "Hidden polyline for previously selected vehicle: $previousSelectedVehicleId (keeping trail data for movement)")
        }
        
        selectedVehicleId = vehicleId
        
        if (vehicleId != null) {
            // Draw polyline for newly selected vehicle (if it has trail data)
            smartTrailManager.drawTrailPolyline(vehicleId, true)
            
            // Force an update for this vehicle to ensure trail data is added and polyline is drawn
            if (vehicleMarkers[vehicleId] != null && activeAnimations[vehicleId] != null) {
                Log.d(TAG, "🔄 Forcing trail data update for newly selected vehicle: $vehicleId")
                // We'll trigger an update on the next vehicle data cycle
            }
            
            Log.d(TAG, "✅ Selected vehicle: $vehicleId - will draw trail polyline and continue receiving movement updates")
        } else {
            // Clear all trail polylines when no vehicle is selected
            smartTrailManager.clearAllTrails()
            Log.d(TAG, "❌ No vehicle selected - cleared all trail polylines")
        }
    }

    /**
     * Stop animation for specific vehicle
     */
    fun stopVehicleAnimation(vehicleId: String) {
        headingAnimators[vehicleId]?.cancel()
        movementAnimators[vehicleId]?.cancel()
        headingAnimators.remove(vehicleId)
        movementAnimators.remove(vehicleId)
        
        activeAnimations[vehicleId]?.isAnimating = false
    }

    /**
     * Stop all animations
     */
    fun stopAllAnimations() {
        // Iterate over snapshots to avoid ConcurrentModificationException
        headingAnimators.values.toList().forEach { it.cancel() }
        movementAnimators.values.toList().forEach { it.cancel() }
        headingAnimators.clear()
        movementAnimators.clear()
        
        activeAnimations.values.forEach { it.isAnimating = false }
        
        Log.d(TAG, "Stopped all movement animations")
    }

    /**
     * Unregister vehicle
     */
    fun unregisterVehicle(vehicleId: String) {
        stopVehicleAnimation(vehicleId)
        vehicleMarkers.remove(vehicleId)
        activeAnimations.remove(vehicleId)
        smartTrailManager.clearVehicleTrail(vehicleId)
        
        Log.d(TAG, "Unregistered vehicle $vehicleId")
    }

    /**
     * Get animation state for a vehicle
     */
    fun getAnimationState(vehicleId: String): AnimationState? {
        return activeAnimations[vehicleId]
    }

    /**
     * Get active animations count
     */
    fun getActiveAnimationsCount(): Int {
        return activeAnimations.count { it.value.isAnimating }
    }

    /**
     * Update marker icon based on vehicle status and zoom level
     */
    private fun updateMarkerIcon(vehicle: Vehicle, marker: Marker) {
        try {
            // Delegate to cluster manager's icon creation logic if available
            clusterManager?.let { cm ->
                val markerOptions = cm.createVehicleMarkerOptions(vehicle, hideBottomCallout = false)
                marker.setIcon(markerOptions.icon)
                marker.rotation = vehicle.heading
                Log.d(TAG, "✅ Updated marker icon for ${vehicle.id} to status ${vehicle.status}")
                return
            }
            
            // Fallback to basic icon updates if cluster manager not available
            val currentZoom = googleMap.cameraPosition.zoom
            val icon = when (vehicle.status) {
                VehicleStatus.ACTIVE -> {
                    com.google.android.gms.maps.model.BitmapDescriptorFactory.defaultMarker(
                        com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_GREEN
                    )
                }
                VehicleStatus.IDLE -> {
                    com.google.android.gms.maps.model.BitmapDescriptorFactory.defaultMarker(
                        com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_YELLOW
                    )
                }
                VehicleStatus.STOPPED -> {
                    com.google.android.gms.maps.model.BitmapDescriptorFactory.defaultMarker(
                        com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_ORANGE
                    )
                }
                VehicleStatus.OFFLINE -> {
                    com.google.android.gms.maps.model.BitmapDescriptorFactory.defaultMarker(
                        com.google.android.gms.maps.model.BitmapDescriptorFactory.HUE_RED
                    )
                }
            }
            marker.setIcon(icon)
            marker.rotation = vehicle.heading
            Log.d(TAG, "✅ Updated marker icon (fallback) for ${vehicle.id} to status ${vehicle.status}")
            
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error updating marker icon for ${vehicle.id}: ${e.message}")
        }
    }

    /**
     * Cleanup resources
     */
    fun cleanup() {
        scope.cancel()
        stopAllAnimations()
        vehicleMarkers.clear()
        vehicleStatuses.clear()
        activeAnimations.clear()
        smartTrailManager.cleanup()
        
        Log.d(TAG, "Enhanced movement manager cleaned up")
    }
    
    /**
     * Perform periodic maintenance on trail data to prevent memory accumulation
     * Call this periodically (e.g., every 60 seconds) to manage memory usage
     */
    fun performTrailMaintenance() {
        // Trim trail history for all vehicles to keep only recent entries
        smartTrailManager.trimAllVehicleTrails()
        
        // Clear stale trails for vehicles that haven't moved in 5 minutes
        smartTrailManager.clearStaleTrails(olderThanMillis = 300000L)
        
        Log.d(TAG, "🧽 Performed trail maintenance - memory optimized")
    }

    // Helper functions
    private fun shouldAnimateVehicle(): Boolean {
        return currentZoomTier != ZoomTier.CLUSTERS
    }
    
    /**
     * Check if vehicle status allows animation
     * Only ACTIVE vehicles should animate, others should update position without animation
     */
    private fun shouldAnimateBasedOnStatus(status: VehicleStatus): Boolean {
        return when (status) {
            VehicleStatus.ACTIVE -> true
            VehicleStatus.IDLE, 
            VehicleStatus.STOPPED, 
            VehicleStatus.OFFLINE -> false
        }
    }
    
    /**
     * Update marker position without animation for non-active vehicles
     */
    private fun updateMarkerPositionWithoutAnimation(vehicle: Vehicle, newPosition: LatLng) {
        val marker = vehicleMarkers[vehicle.id] ?: return
        val animationState = activeAnimations[vehicle.id] ?: return
        
        // Stop any existing animation for this vehicle
        stopVehicleAnimation(vehicle.id)
        
        // Update marker position immediately without animation
        marker.position = newPosition
        marker.rotation = vehicle.heading
        
        // Update animation state to reflect new position
        animationState.currentPosition = newPosition
        animationState.targetPosition = newPosition
        animationState.currentHeading = vehicle.heading
        animationState.targetHeading = vehicle.heading
        animationState.isAnimating = false
        
        Log.d(TAG, "✅ Updated ${vehicle.status} vehicle ${vehicle.id} position without animation to $newPosition")
    }

    private fun parseTrailCoordinates(vehicle: Vehicle): List<LatLng> {
        // First try the new trail format (array of coordinates)
        vehicle.trail?.let { trail ->
            if (trail.isNotEmpty()) {
                Log.d(TAG, "Using trail data for ${vehicle.id}: ${trail.size} coordinates")
                return trail.take(8) // Maximum 8 points for performance
            }
        }
        
        // Fallback to legacy latestPositions string format
        vehicle.latestPositions?.let { positions ->
            if (positions.isNotBlank()) {
                return try {
                    val coords = positions.split(";").mapNotNull { coord ->
                        val parts = coord.split("/")
                        if (parts.size == 2) {
                            val lat = parts[0].toDoubleOrNull()
                            val lng = parts[1].toDoubleOrNull()
                            if (lat != null && lng != null) {
                                LatLng(lat, lng)
                            } else null
                        } else null
                    }
                    Log.d(TAG, "Using latestPositions data for ${vehicle.id}: ${coords.size} coordinates")
                    coords
                } catch (e: Exception) {
                    Log.e(TAG, "Error parsing latestPositions: $positions", e)
                    emptyList()
                }
            }
        }
        
        // Fallback to current position if no trail data
        Log.d(TAG, "No trail data for ${vehicle.id}, using current position")
        return listOf(LatLng(vehicle.latitude, vehicle.longitude))
    }

    private fun calculateShortestRotation(from: Float, to: Float): Float {
        var diff = to - from
        while (diff > 180f) diff -= 360f
        while (diff < -180f) diff += 360f
        return diff
    }
    
    /**
     * Calculate bearing between two points in degrees (0° = North)
     */
    private fun calculateBearing(start: LatLng, end: LatLng): Float {
        val deltaLat = end.latitude - start.latitude
        val deltaLng = end.longitude - start.longitude
        
        // Calculate bearing using atan2
        var bearing = Math.atan2(deltaLng, deltaLat) * (180.0 / Math.PI)
        
        // Convert from mathematical angle to compass bearing (0° = North)
        bearing = (90 - bearing + 360) % 360
        
        return bearing.toFloat()
    }
    
    /**
     * Calculate distance between two points in meters (simplified)
     */
    private fun calculateDistance(start: LatLng, end: LatLng): Double {
        val deltaLat = end.latitude - start.latitude
        val deltaLng = end.longitude - start.longitude
        return sqrt(deltaLat * deltaLat + deltaLng * deltaLng)
    }

    private fun normalizeHeading(heading: Float): Float {
        var normalized = heading % 360f
        if (normalized < 0f) normalized += 360f
        return normalized
    }

    private fun easeInOutCubic(t: Float): Float {
        return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
    }

    private fun createSmoothPath(start: LatLng, end: LatLng): List<LatLng> {
        val waypoints = mutableListOf<LatLng>()
        val steps = 8
        
        for (i in 0..steps) {
            val progress = i.toFloat() / steps
            val lat = start.latitude + (end.latitude - start.latitude) * progress
            val lng = start.longitude + (end.longitude - start.longitude) * progress
            waypoints.add(LatLng(lat, lng))
        }
        
        return waypoints
    }

    private fun interpolateAlongPath(path: List<LatLng>, progress: Float): LatLng {
        if (path.isEmpty()) return LatLng(0.0, 0.0)
        if (path.size == 1) return path[0]
        
        val scaledProgress = progress * (path.size - 1)
        val index = scaledProgress.toInt().coerceIn(0, path.size - 2)
        val segmentProgress = scaledProgress - index
        
        val start = path[index]
        val end = path[index + 1]
        
        val lat = start.latitude + (end.latitude - start.latitude) * segmentProgress
        val lng = start.longitude + (end.longitude - start.longitude) * segmentProgress
        
        return LatLng(lat, lng)
    }
}
