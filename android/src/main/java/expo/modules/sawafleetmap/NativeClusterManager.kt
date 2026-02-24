package expo.modules.sawafleetmap

import android.content.Context
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import expo.modules.sawafleetmap.models.Vehicle
import expo.modules.sawafleetmap.models.VehicleStatus
import kotlinx.coroutines.*
import kotlin.math.*

/**
 * Waze-style clustering data structures
 */
data class VehicleCluster(
    val vehicles: MutableList<Vehicle> = mutableListOf(),
    val centerLat: Double,
    val centerLng: Double
) {
    val count: Int get() = vehicles.size
    val centerLatLng: LatLng get() = LatLng(centerLat, centerLng)
}

/**
 * Native ClusterManager with Waze-style clustering
 * Smart distance-based clustering with custom car markers
 */
class NativeClusterManager(
    private val context: Context,
    private val googleMap: GoogleMap
) {
    companion object {
        private const val TAG = "NativeClusterManager"
        private const val BASE_CLUSTER_RADIUS_METERS = 8000.0 // Base cluster radius (8km)
        private const val MIN_ZOOM_FOR_CLUSTERING = 16.0f // Don't cluster when zoomed in very close
        private const val CAR_ICON_SIZE_SMALL = 180 // Minimum size for individual vehicles
        private const val CAR_ICON_SIZE_LARGE = 180 // Minimum size for individual vehicles
        private const val ZOOM_THRESHOLD_FOR_LARGE_ICONS = 12.0f // Zoom level to switch to larger icons
        private const val MIN_CLUSTER_SIZE = 2 // Minimum vehicles to form a cluster
    }
    
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    val currentMarkers = mutableMapOf<String, Marker>()
    private val isolatedMarkers = mutableMapOf<String, Marker>()
    private val markerOptions = mutableMapOf<String, MarkerOptions>()
    private var focusedVehicleId: String? = null
    private var focusCalloutMarker: Marker? = null
    private val activeCalloutMarkers = mutableListOf<Marker>()
    
    // Track selected vehicle for marker visibility persistence
    private var selectedVehicleId: String? = null
    private var isShowingOnlySelected: Boolean = false
    
    // Ring visualization for testing
    private var innerRingCircle: com.google.android.gms.maps.model.Circle? = null
    private var outerRingCircle: com.google.android.gms.maps.model.Circle? = null
    private var showRingVisualization: Boolean = false // Disabled for clean map
    
    // Zoom tier management - Updated to support clustering at CLOSE_VIEW
    private var currentZoomTier: ZoomTier = ZoomTier.CLUSTERS // Default to clusters to prevent animations
    private val FAR_VIEW_MAX = 8.0f          // 0-8: Far view with large clusters
    private val MEDIUM_VIEW_MAX = 11.0f      // 8-11: Medium view with medium clusters
    private val CLOSE_VIEW_MAX = 14.0f       // 11-14: Close view with tight clusters
    private val DETAILED_VIEW_MAX = 16.0f    // 14-16: Detailed view with very tight clusters
    // 16+: Individual vehicles only
    
    enum class ZoomTier {
        CLUSTERS,    // 0-14: Vehicles are clustered
        INDIVIDUAL,  // 14-16: Individual vehicles visible
        DETAILED     // 16+: Detailed view
    }
    
    private var carMarkerBitmapActiveSmall: BitmapDescriptor? = null
    private var carMarkerBitmapActiveLarge: BitmapDescriptor? = null
    private var carMarkerBitmapOfflineSmall: BitmapDescriptor? = null
    private var carMarkerBitmapOfflineLarge: BitmapDescriptor? = null
    private var carMarkerBitmapStopSmall: BitmapDescriptor? = null
    private var carMarkerBitmapStopLarge: BitmapDescriptor? = null
    private val customClusterGenerator = CustomClusterMarkerGenerator(context)
    // URL-based icon cache for custom vehicle markers
    private val vehicleIconCache = VehicleIconCache(context)
    // Enhanced movement management system
    private val smartTrailManager = SmartTrailManager(googleMap)
    private val enhancedMovementManager = EnhancedMovementManager(googleMap, smartTrailManager, this)
    
    init {
        // Initialize zoom tier based on current zoom level
        val currentZoom = googleMap.cameraPosition.zoom
        currentZoomTier = getZoomTier(currentZoom)
        
        // Initialize enhanced movement manager
        enhancedMovementManager.onZoomChanged(currentZoom)
        
        Log.d(TAG, "NativeClusterManager initialized - Waze-style clustering with enhanced movement")
        Log.d(TAG, "🚗 ClusterManager initialized - Current zoom: $currentZoom, Tier: $currentZoomTier")
        initializeCarMarker()
    }
    
        /**
     * Load and prepare car markers with proper scaling and aspect ratio preservation
     * Creates density-aware icons that look sharp on all screen densities
     */
    private fun initializeCarMarker() {
        try {
            // Load car icons for different statuses
            val carActiveId = context.resources.getIdentifier("car_active", "drawable", context.packageName)
            val carOfflineId = context.resources.getIdentifier("car_offline", "drawable", context.packageName)
            val carStopId = context.resources.getIdentifier("car_stop", "drawable", context.packageName)
            
            if (carActiveId != 0 && carOfflineId != 0 && carStopId != 0) {
                // Create scaled icons for each status with proper aspect ratio preservation
                carMarkerBitmapActiveSmall = createCarMarkerIcon(carActiveId, 32) // 32dp for all zoom levels
                carMarkerBitmapActiveLarge = createCarMarkerIcon(carActiveId, 32) // 32dp for all zoom levels
                
                carMarkerBitmapOfflineSmall = createCarMarkerIcon(carOfflineId, 32)
                carMarkerBitmapOfflineLarge = createCarMarkerIcon(carOfflineId, 32)
                
                carMarkerBitmapStopSmall = createCarMarkerIcon(carStopId, 32)
                carMarkerBitmapStopLarge = createCarMarkerIcon(carStopId, 32)
                
                Log.d(TAG, "✅ Status-based car markers loaded successfully (density-aware: 32dp for all zoom levels)")
            } else {
                Log.w(TAG, "⚠️ One or more car status icons not found, using default markers")
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error loading car markers: ${e.message}")
        }
    }
    
    /**
     * Create a properly scaled car marker icon with aspect ratio preservation
     * @param resId Drawable resource ID
     * @param sizeDp Size in density-independent pixels
     * @return BitmapDescriptor for use with Google Maps markers
     */
    private fun createCarMarkerIcon(resId: Int, sizeDp: Int): BitmapDescriptor? {
        return try {
            // Convert dp to pixels based on screen density
            val density = context.resources.displayMetrics.density
            val sizePx = (sizeDp * density).toInt()
            
            // Load the drawable resource
            val drawable = ContextCompat.getDrawable(context, resId)
            if (drawable == null) {
                Log.w(TAG, "⚠️ Could not load drawable resource: $resId")
                return null
            }
            
            // Convert drawable to bitmap
            val originalBitmap = if (drawable is BitmapDrawable) {
                drawable.bitmap
            } else {
                // For vector drawables or other types
                val bitmap = Bitmap.createBitmap(
                    drawable.intrinsicWidth.takeIf { it > 0 } ?: sizePx,
                    drawable.intrinsicHeight.takeIf { it > 0 } ?: sizePx,
                    Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                bitmap
            }
            
            // Calculate scaled dimensions while preserving aspect ratio
            val originalWidth = originalBitmap.width
            val originalHeight = originalBitmap.height
            val aspectRatio = originalWidth.toFloat() / originalHeight.toFloat()
            
            val scaledWidth: Int
            val scaledHeight: Int
            
            if (aspectRatio > 1f) {
                // Width is larger - scale based on width
                scaledWidth = sizePx
                scaledHeight = (sizePx / aspectRatio).toInt()
            } else {
                // Height is larger or equal - scale based on height
                scaledHeight = sizePx
                scaledWidth = (sizePx * aspectRatio).toInt()
            }
            
            // Create high-quality scaled bitmap
            val scaledBitmap = Bitmap.createScaledBitmap(
                originalBitmap, 
                scaledWidth, 
                scaledHeight, 
                true // Use high-quality filtering for sharp results
            )
            
            Log.d(TAG, "🔧 Created marker icon: ${originalWidth}x${originalHeight} → ${scaledWidth}x${scaledHeight} (${sizeDp}dp)")
            
            BitmapDescriptorFactory.fromBitmap(scaledBitmap)
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error creating car marker icon: ${e.message}")
            null
        }
    }
    

    

    
    /**
     * Create custom cluster marker with car image and callout
     */
    private fun createClusterMarker(cluster: VehicleCluster): BitmapDescriptor {
        val labelText = cluster.vehicles.firstOrNull()?.numberPlate ?: ""
        val currentZoom = googleMap.cameraPosition.zoom
        return customClusterGenerator.createClusterMarker(cluster.count, labelText, currentZoom)
    }
    
    /**
     * Calculate distance between two points in meters
     */
    private fun calculateDistance(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val earthRadius = 6371000.0 // Earth radius in meters
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return earthRadius * c
    }
    
    /**
     * Smart hierarchical clustering algorithm that creates multiple cluster levels
     */
    private fun clusterVehicles(vehicles: List<Vehicle>): List<VehicleCluster> {
        val currentZoom = googleMap.cameraPosition.zoom
        
        // Clustering at first three levels (FAR_VIEW, MEDIUM_VIEW, and CLOSE_VIEW)
        // Show individual vehicles from DETAILED_VIEW onwards (zoom 14+)
        if (currentZoom > CLOSE_VIEW_MAX) {
            Log.d(TAG, "📍 Zoom level $currentZoom > $CLOSE_VIEW_MAX, showing individual vehicles (DETAILED_VIEW+)")
            return vehicles.map { vehicle ->
                VehicleCluster(
                    vehicles = mutableListOf(vehicle),
                    centerLat = vehicle.latitude,
                    centerLng = vehicle.longitude
                )
            }
        }
        
        // Dynamic clustering radius that scales exponentially with zoom level
        // Formula: radius = baseRadius * 2^(maxZoom - currentZoom) * scaleFactor
        // This creates progressively larger clusters as you zoom out
        val dynamicRadius = when {
            currentZoom <= 5.0f -> {
                // Ultra far view (continent level): Very aggressive clustering (100-150km)
                BASE_CLUSTER_RADIUS_METERS * 15.0
            }
            currentZoom <= FAR_VIEW_MAX -> {
                // Far view (multi-country): Aggressive clustering (50-80km)
                val zoomFactor = (FAR_VIEW_MAX - currentZoom) / FAR_VIEW_MAX
                BASE_CLUSTER_RADIUS_METERS * (6.0 + zoomFactor * 4.0)
            }
            currentZoom <= MEDIUM_VIEW_MAX -> {
                // Medium view (country/region): Moderate clustering (20-40km)
                val zoomFactor = (MEDIUM_VIEW_MAX - currentZoom) / (MEDIUM_VIEW_MAX - FAR_VIEW_MAX)
                BASE_CLUSTER_RADIUS_METERS * (2.5 + zoomFactor * 2.5)
            }
            currentZoom <= CLOSE_VIEW_MAX -> {
                // Close view (city): Tight clustering (8-15km)
                val zoomFactor = (CLOSE_VIEW_MAX - currentZoom) / (CLOSE_VIEW_MAX - MEDIUM_VIEW_MAX)
                BASE_CLUSTER_RADIUS_METERS * (1.0 + zoomFactor * 0.8)
            }
            else -> BASE_CLUSTER_RADIUS_METERS // Fallback
        }
        
        Log.d(TAG, "🔍 Clustering at zoom $currentZoom with radius ${dynamicRadius}m for ${vehicles.size} vehicles (MIN_CLUSTER_SIZE=$MIN_CLUSTER_SIZE) - FAR_VIEW, MEDIUM_VIEW, and CLOSE_VIEW")
        
        val clusters = mutableListOf<VehicleCluster>()
        val processed = mutableSetOf<String>()
        
        for (vehicle in vehicles) {
            if (processed.contains(vehicle.id)) continue
            
            val nearbyVehicles = mutableListOf<Vehicle>()
            nearbyVehicles.add(vehicle)
            processed.add(vehicle.id)
            
            // Find all nearby vehicles within dynamic radius
            for (otherVehicle in vehicles) {
                if (processed.contains(otherVehicle.id)) continue
                
                val distance = calculateDistance(
                    vehicle.latitude, vehicle.longitude,
                    otherVehicle.latitude, otherVehicle.longitude
                )
                
                if (distance <= dynamicRadius) {
                    nearbyVehicles.add(otherVehicle)
                    processed.add(otherVehicle.id)
                }
            }
            
            // Create cluster regardless of size (individual vehicles will have size 1)
            // Calculate center point of cluster
            val centerLat = nearbyVehicles.map { it.latitude }.average()
            val centerLng = nearbyVehicles.map { it.longitude }.average()

            clusters.add(VehicleCluster(
                vehicles = nearbyVehicles,
                centerLat = centerLat,
                centerLng = centerLng
            ))

            if (nearbyVehicles.size >= MIN_CLUSTER_SIZE) {
                Log.d(TAG, "🔗 Created cluster with ${nearbyVehicles.size} vehicles at ($centerLat, $centerLng)")
            }
        }
        
        // Handle any remaining unprocessed vehicles (shouldn't happen with the logic above)
        for (vehicle in vehicles) {
            if (!processed.contains(vehicle.id)) {
                clusters.add(VehicleCluster(
                    vehicles = mutableListOf(vehicle),
                    centerLat = vehicle.latitude,
                    centerLng = vehicle.longitude
                ))
            }
        }
        
        Log.d(TAG, "🔄 Clustered ${vehicles.size} vehicles into ${clusters.size} clusters")
        return clusters
    }
    
    /**
     * Update vehicles with Waze-style clustering
     */
    fun updateVehicles(vehicles: List<Vehicle>, preserveActiveMarker: String? = null, dataChanged: Boolean = false) {
        scope.launch {
            try {
                Log.d(TAG, "🗺️ Updating ${vehicles.size} vehicles with clustering")
                
                // Store active marker info if we need to preserve it
                val activeMarkerInfo = if (preserveActiveMarker != null) {
                    currentMarkers[preserveActiveMarker]?.let { marker ->
                        marker.tag as? Vehicle
                    }
                } else null
                
                // If we have an active marker, preserve it and only update other markers
                val activeMarker = if (preserveActiveMarker != null) {
                    currentMarkers[preserveActiveMarker]
                } else null
                
                // Clear existing markers except the active one
                currentMarkers.values.forEach { marker ->
                    if (marker != activeMarker) {
                        marker.remove()
                    }
                }
                currentMarkers.clear()
                if (activeMarker != null) {
                    currentMarkers[preserveActiveMarker!!] = activeMarker
                }
                focusedVehicleId = null
                
                // Create clusters
                val clusters = clusterVehicles(vehicles)
                
                // Add markers for each cluster
                for (cluster in clusters) {
                    if (cluster.count == 1) {
                        // Single vehicle - use individual marker with callout
                        val vehicle = cluster.vehicles.first()
                        val isActiveMarker = preserveActiveMarker == vehicle.id
                        
                        // Skip creating marker if it's the active one (already preserved)
                        if (!isActiveMarker) {
                            // Check if marker already exists and can be updated instead of recreated
                            val existingMarker = currentMarkers[vehicle.id]
                            if (existingMarker != null && existingMarker.tag is Vehicle) {
                                // Update marker properties but DON'T set position here - let EnhancedMovementManager handle position updates
                                // This prevents conflicts between direct position setting and smooth animations
                                existingMarker.rotation = vehicle.heading  // Update rotation immediately for responsiveness
                                existingMarker.tag = vehicle
                                
                                // Apply marker visibility based on current selection state
                                if (isShowingOnlySelected && selectedVehicleId != null) {
                                    existingMarker.isVisible = (vehicle.id == selectedVehicleId)
                                } else {
                                    existingMarker.isVisible = true
                                }
                                
                                Log.d(TAG, "🔄 Updated existing marker: ${vehicle.numberPlate}")
                            } else {
                                // Create new marker
                                val options = createVehicleMarkerOptions(vehicle, hideBottomCallout = false)
                                val marker = googleMap.addMarker(options)
                                if (marker != null) {
                                    marker.tag = vehicle

                                    // Apply marker visibility based on current selection state
                                    if (isShowingOnlySelected && selectedVehicleId != null) {
                                        marker.isVisible = (vehicle.id == selectedVehicleId)
                                    } else {
                                        marker.isVisible = true
                                    }

                                    currentMarkers[vehicle.id] = marker
                                    markerOptions[vehicle.id] = options

                                    // Load custom icon asynchronously (if vehicle has icon URL)
                                    loadAndApplyMarkerIcon(marker, vehicle)

                                    // Register with enhanced movement manager
                                    enhancedMovementManager.registerVehicle(vehicle, marker)

                                    Log.d(TAG, "✅ Added individual marker: ${vehicle.numberPlate}")
                                }
                            }
                        } else {
                            Log.d(TAG, "✅ Preserved active marker: ${vehicle.numberPlate}")
                        }
                    } else {
                        // Multiple vehicles - use cluster marker
                        val clusterIcon = createClusterMarker(cluster)
                        val options = MarkerOptions()
                            .position(cluster.centerLatLng)
                            .icon(clusterIcon)
                            .title("${cluster.count} vehicles")
                            .snippet(cluster.vehicles.joinToString(", ") { it.numberPlate })
                            .anchor(0.5f, 0.5f) // Center the cluster marker
                        
                        val marker = googleMap.addMarker(options)
                        val clusterId = "cluster_${cluster.centerLat}_${cluster.centerLng}"
                        if (marker != null) {
                            marker.tag = cluster // Store cluster data for breaking
                            
                            // Apply marker visibility based on current selection state
                            // Cluster markers are always visible when not in selection mode
                            if (isShowingOnlySelected && selectedVehicleId != null) {
                                // Hide cluster markers when showing only selected vehicle
                                marker.isVisible = false
                            } else {
                                marker.isVisible = true
                            }
                            
                            currentMarkers[clusterId] = marker
                            markerOptions[clusterId] = options
                            Log.d(TAG, "✅ Added cluster with ${cluster.count} vehicles")
                        }
                    }
                }
                
                Log.d(TAG, "📍 Total markers: ${currentMarkers.size} for ${vehicles.size} vehicles in ${clusters.size} clusters")
                val individualCount = clusters.count { it.count == 1 }
                val clusterCount = clusters.count { it.count > 1 }
                val totalClustered = clusters.filter { it.count > 1 }.sumOf { it.count }
                Log.d(TAG, "🔍 Clustering summary: $individualCount individual, $clusterCount clusters (containing $totalClustered vehicles)")
                
                // Process enhanced movement animations for all vehicles (including selected)
                if (dataChanged) {
                    for (vehicle in vehicles) {
                        val marker = currentMarkers[vehicle.id]
                        if (marker != null) {
                            enhancedMovementManager.updateVehicle(vehicle)
                        }
                    }
                }

                // Update focus callout if in detailed view (for bottom callouts)
                // Skip custom callouts if we have an active marker
                val zoom = googleMap.cameraPosition.zoom
                if (zoom > 14.0f && preserveActiveMarker == null && focusedVehicleId == null) {
                    updateCalloutsForRings(googleMap.cameraPosition.target)
                } else {
                    hideAllCallouts()
                }
                
                // Update ring visualization for testing
                createRingVisualization(googleMap.cameraPosition.target)
                
                // Update preserved active marker to hide bottom callout
                if (activeMarkerInfo != null && preserveActiveMarker != null && activeMarker != null) {
                    // Update the preserved marker to hide bottom callout
                    activeMarker.title = ""
                    activeMarker.snippet = ""
                    Log.d(TAG, "🔄 Active marker preserved and bottom callout hidden: ${activeMarkerInfo.name}")
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error updating vehicles: ${e.message}", e)
            }
        }
    }

    /**
     * Update focused vehicle to the nearest visible individual marker to the given target
     * This shows bottom callouts for markers near the center
     */
    fun updateFocusToNearest(target: LatLng) {
        val currentZoom = googleMap.cameraPosition.zoom
        if (currentZoom <= 14.0f) {
            hideFocusCallout()
            focusedVehicleId = null
            return
        }

        var nearestEntry: Map.Entry<String, Marker>? = null
        var nearestDistance = Double.MAX_VALUE

        for ((id, marker) in currentMarkers) {
            if (id.startsWith("cluster_")) continue
            val d = calculateDistance(
                target.latitude, target.longitude,
                marker.position.latitude, marker.position.longitude
            )
            if (d < nearestDistance) {
                nearestDistance = d
                nearestEntry = java.util.AbstractMap.SimpleEntry(id, marker)
            }
        }

        val newFocusedId = nearestEntry?.key
        if (newFocusedId != null && newFocusedId != focusedVehicleId) {
            // Check if the nearest marker is visible before showing callout
            val nearestMarker = nearestEntry!!.value
            if (nearestMarker.isVisible) {
                // Always hide previous callout first, then show new one after animation
                hideFocusCallout()
                scope.launch {
                    delay(200) // Wait for hide animation to complete
                    if (focusedVehicleId == null) { // Only show if still no focus
                        focusedVehicleId = newFocusedId
                        showFocusCallout(nearestMarker)
                    }
                }
            }
        } else if (newFocusedId == null && focusedVehicleId != null) {
            // No vehicle found, clear focus
            hideFocusCallout()
            focusedVehicleId = null
        }
    }

    /**
     * Ring-based callouts: inner ring shows all callouts, outer ring shows up to 3 non-overlapping nearest
     */
    fun updateCalloutsForRings(target: LatLng) {
        val projection = googleMap.projection
        val dm = context.resources.displayMetrics
        val screenWidth = dm.widthPixels
        val screenHeight = dm.heightPixels
        val margin = 70 // px boundary margin

        // Clear all existing multi-callouts
        hideAllCallouts()

        // Build candidate list of individual markers inside boundary
        val centerPt = projection.toScreenLocation(target)
        val candidates = mutableListOf<Pair<Marker, android.graphics.Point>>()
        for ((id, marker) in currentMarkers) {
            if (id.startsWith("cluster_")) continue
            // Skip the currently focused marker to avoid duplicate callouts
            if (focusedVehicleId != null && id == focusedVehicleId) continue
            // Skip markers that have empty title (active markers with info windows)
            if (marker.title.isNullOrEmpty()) continue
            // Skip invisible markers (hidden during selection)
            if (!marker.isVisible) continue
            val pt = projection.toScreenLocation(marker.position)
            if (pt.x < margin || pt.x > screenWidth - margin || pt.y < margin || pt.y > screenHeight - margin) {
                continue
            }
            candidates.add(marker to pt)
        }

        val zoom = googleMap.cameraPosition.zoom
        if (zoom > 16f) {
            // Very detailed: show callouts for all candidates, but de-overlap tightly parked by 40px
            showNonOverlappingCallouts(candidates, centerPt, maxCount = Int.MAX_VALUE, minSeparationPx = 40)
            return
        }

        // Define ring radii in px based on zoom
        val innerR = when {
            zoom > 15f -> 140
            else -> 110
        }
        val outerR = when {
            zoom > 15f -> 240
            else -> 200
        }

        val inner = mutableListOf<Pair<Marker, android.graphics.Point>>()
        val outer = mutableListOf<Pair<Marker, android.graphics.Point>>()
        for ((m, pt) in candidates) {
            val dx = (pt.x - centerPt.x).toDouble()
            val dy = (pt.y - centerPt.y).toDouble()
            val dist = kotlin.math.sqrt(dx*dx + dy*dy)
            if (dist <= innerR) inner.add(m to pt) else if (dist <= outerR) outer.add(m to pt)
        }

        // Inner ring: show all
        for ((marker, _) in inner) {
            activeCalloutMarkers.add(createAnimatedCallout(marker))
        }

        // Outer ring: up to 3 closest, non-overlapping by 56px
        outer.sortBy { (_, pt) ->
            val dx = (pt.x - centerPt.x).toDouble(); val dy = (pt.y - centerPt.y).toDouble(); kotlin.math.sqrt(dx*dx + dy*dy)
        }
        val chosen = mutableListOf<Pair<Marker, android.graphics.Point>>()
        for ((marker, pt) in outer) {
            if (chosen.size >= 3) break
            var overlaps = false
            for ((_, cpt) in chosen) {
                val dx = (pt.x - cpt.x).toDouble(); val dy = (pt.y - cpt.y).toDouble()
                if (kotlin.math.sqrt(dx*dx + dy*dy) < 56) { overlaps = true; break }
            }
            if (!overlaps) chosen.add(marker to pt)
        }
        for ((marker, _) in chosen) {
            activeCalloutMarkers.add(createAnimatedCallout(marker))
        }
    }

    private fun createAnimatedCallout(vehicleMarker: Marker): Marker {
        val title = vehicleMarker.title ?: "Vehicle"
        val calloutIcon = createCalloutBitmap(title)
        val projection = googleMap.projection
        val basePoint = projection.toScreenLocation(vehicleMarker.position)
        val startPoint = android.graphics.Point(basePoint.x, basePoint.y + 12)
        val endPoint = android.graphics.Point(basePoint.x, basePoint.y + 34)
        val startLatLng = safeFromScreenLocation(startPoint) ?: vehicleMarker.position

        val callout = googleMap.addMarker(
            MarkerOptions()
                .position(startLatLng)
                .icon(calloutIcon)
                .anchor(0.5f, 0f)
                .zIndex(1000f)
        )
        callout?.alpha = 0f

        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 220
        animator.interpolator = AccelerateDecelerateInterpolator()
        animator.addUpdateListener { a ->
            val t = a.animatedFraction
            val x = (startPoint.x + (endPoint.x - startPoint.x) * t).toInt()
            val y = (startPoint.y + (endPoint.y - startPoint.y) * t).toInt()
            val latLng = safeFromScreenLocation(android.graphics.Point(x, y)) ?: vehicleMarker.position
            callout?.position = latLng
            callout?.alpha = t
        }
        animator.start()
        return callout!!
    }

    private fun hideAllCallouts() {
        // Animate and remove all active callouts
        if (activeCalloutMarkers.isEmpty() && focusCalloutMarker == null) return
        val toRemove = mutableListOf<Marker>()
        toRemove.addAll(activeCalloutMarkers)
        focusCalloutMarker?.let { toRemove.add(it) }
        activeCalloutMarkers.clear()
        focusCalloutMarker = null

        val projection = googleMap.projection
        for (callout in toRemove) {
            val start = projection.toScreenLocation(callout.position)
            val end = android.graphics.Point(start.x, start.y - 8)
            val animator = ValueAnimator.ofFloat(0f, 1f)
            animator.duration = 160
            animator.interpolator = AccelerateDecelerateInterpolator()
            animator.addUpdateListener { a ->
                val t = a.animatedFraction
                val x = (start.x + (end.x - start.x) * t).toInt()
                val y = (start.y + (end.y - start.y) * t).toInt()
                val latLng = safeFromScreenLocation(android.graphics.Point(x, y)) ?: callout.position
                callout.position = latLng
                callout.alpha = 1f - t
            }
            animator.start()
            scope.launch { delay(170); callout.remove() }
        }
    }

    private fun showNonOverlappingCallouts(
        candidates: List<Pair<Marker, android.graphics.Point>>,
        centerPt: android.graphics.Point,
        maxCount: Int,
        minSeparationPx: Int
    ) {
        // Sort by distance to center
        val sorted = candidates.sortedBy { pair ->
            val dx = (pair.second.x - centerPt.x).toDouble()
            val dy = (pair.second.y - centerPt.y).toDouble()
            kotlin.math.sqrt(dx * dx + dy * dy)
        }

        val chosen = mutableListOf<Pair<Marker, android.graphics.Point>>()
        for (entry in sorted) {
            if (chosen.size >= maxCount) break
            var overlaps = false
            for (c in chosen) {
                val dx = (entry.second.x - c.second.x).toDouble()
                val dy = (entry.second.y - c.second.y).toDouble()
                if (kotlin.math.sqrt(dx * dx + dy * dy) < minSeparationPx) { overlaps = true; break }
            }
            if (!overlaps) chosen.add(entry)
        }

        for ((marker, _) in chosen) {
            activeCalloutMarkers.add(createAnimatedCallout(marker))
        }
    }

    private fun hideFocusCallout() {
        focusCalloutMarker?.let { callout ->
            // FadeOutUp: animate alpha to 0 and slide up by 8px
            val projection = googleMap.projection
            val startPoint = projection.toScreenLocation(callout.position)
            val endPoint = android.graphics.Point(startPoint.x, startPoint.y - 8)

            val animator = ValueAnimator.ofFloat(0f, 1f)
            animator.duration = 180
            animator.interpolator = AccelerateDecelerateInterpolator()
            animator.addUpdateListener { a ->
                val t = a.animatedFraction
                val x = (startPoint.x + (endPoint.x - startPoint.x) * t).toInt()
                val y = (startPoint.y + (endPoint.y - startPoint.y) * t).toInt()
                val latLng = safeFromScreenLocation(android.graphics.Point(x, y)) ?: callout.position
                callout.position = latLng
                callout.alpha = 1f - t
            }
            animator.start()

            scope.launch {
                delay(190)
                callout.remove()
                focusCalloutMarker = null
            }
        }
    }

    private fun showFocusCallout(vehicleMarker: Marker) {
        val title = vehicleMarker.title ?: "Vehicle"
        val icon = createCalloutBitmap(title)
        val projection = googleMap.projection

        // Position callout below the vehicle marker by +34px in screen coords
        val basePoint = projection.toScreenLocation(vehicleMarker.position)
        val startPoint = android.graphics.Point(basePoint.x, basePoint.y + 12) // start slightly lower
        val endPoint = android.graphics.Point(basePoint.x, basePoint.y + 34)

        val startLatLng = safeFromScreenLocation(startPoint) ?: vehicleMarker.position

        val callout = googleMap.addMarker(
            MarkerOptions()
                .position(startLatLng)
                .icon(icon)
                .anchor(0.5f, 0f) // top-center of bubble
                .zIndex(1000f)
        )
        focusCalloutMarker = callout
        callout?.alpha = 0f

        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 220
        animator.interpolator = AccelerateDecelerateInterpolator()
        animator.addUpdateListener { a ->
            val t = a.animatedFraction
            val x = (startPoint.x + (endPoint.x - startPoint.x) * t).toInt()
            val y = (startPoint.y + (endPoint.y - startPoint.y) * t).toInt()
            val latLng = safeFromScreenLocation(android.graphics.Point(x, y)) ?: vehicleMarker.position
            callout?.position = latLng
            callout?.alpha = t
        }
        animator.start()
    }

    // Safely convert screen coordinates to LatLng, guarding against transient nulls from the map during transitions
    private fun safeFromScreenLocation(point: android.graphics.Point): LatLng? {
        return try {
            googleMap.projection.fromScreenLocation(point)
        } catch (e: Exception) {
            Log.w(TAG, "fromScreenLocation failed: ${e.message}")
            null
        }
    }

    private fun dpToPx(dp: Float): Int {
        val density = context.resources.displayMetrics.density
        return (dp * density + 0.5f).toInt()
    }

    private fun createCalloutBitmap(text: String): BitmapDescriptor {
        val paddingH = dpToPx(10f)
        val paddingV = dpToPx(6f)
        val radius = dpToPx(12f).toFloat()

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dpToPx(13f).toFloat()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bounds = Rect()
        textPaint.getTextBounds(text, 0, text.length, bounds)

        val width = bounds.width() + paddingH * 2
        val height = bounds.height() + paddingV * 2

        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(dpToPx(36f)), height.coerceAtLeast(dpToPx(24f)), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Bubble background #313131 with rounded corners
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#313131")
            style = Paint.Style.FILL
        }
        val rect = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        // Draw centered text
        val x = bitmap.width / 2f
        val y = (bitmap.height / 2f) - (textPaint.descent() + textPaint.ascent()) / 2
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, x, y, textPaint)

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }
    
    
    
    /**
     * Create marker options for individual vehicle using zoom-based car icon sizing with status-based icons
     */
    fun createVehicleMarkerOptions(vehicle: Vehicle, hideBottomCallout: Boolean = false): MarkerOptions {
        // Hide bottom callout if this vehicle is currently selected
        val shouldHideCallout = hideBottomCallout || (selectedVehicleId != null && vehicle.id == selectedVehicleId)
        val currentZoom = googleMap.cameraPosition.zoom

        // Choose default icon based on vehicle status and zoom level (used as fallback)
        val defaultIcon = getDefaultIcon(vehicle.status, currentZoom >= ZOOM_THRESHOLD_FOR_LARGE_ICONS)

        return MarkerOptions()
            .position(LatLng(vehicle.latitude, vehicle.longitude))
            .icon(defaultIcon)
            .anchor(0.5f, 0.5f) // Center anchor
            .rotation(vehicle.heading) // Apply vehicle heading to rotate the icon
            .title(if (shouldHideCallout) "" else vehicle.name) // Bottom callout title
            .snippet(if (shouldHideCallout) "" else vehicle.status.name.lowercase().replaceFirstChar { it.uppercase() }) // Bottom callout snippet
    }

    /**
     * Get default icon based on status and zoom (fallback)
     */
    private fun getDefaultIcon(status: VehicleStatus, isLarge: Boolean): BitmapDescriptor {
        return if (isLarge) {
            when (status) {
                VehicleStatus.ACTIVE -> carMarkerBitmapActiveLarge
                VehicleStatus.IDLE -> carMarkerBitmapStopLarge
                VehicleStatus.STOPPED -> carMarkerBitmapStopLarge
                VehicleStatus.OFFLINE -> carMarkerBitmapOfflineLarge
            }
        } else {
            when (status) {
                VehicleStatus.ACTIVE -> carMarkerBitmapActiveSmall
                VehicleStatus.IDLE -> carMarkerBitmapStopSmall
                VehicleStatus.STOPPED -> carMarkerBitmapStopSmall
                VehicleStatus.OFFLINE -> carMarkerBitmapOfflineSmall
            }
        } ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN)
    }

    /**
     * Load and apply custom icon for vehicle marker (async with URL support)
     * Called after marker is created to update with custom icon if available
     */
    fun loadAndApplyMarkerIcon(marker: Marker, vehicle: Vehicle) {
        // Fixed size: 22dp width x 34dp height (optimized for mobile)
        val widthDp = 22
        val heightDp = 34

        // Load icon from cache (URL or fallback to local asset)
        vehicleIconCache.loadIcon(
            iconURL = vehicle.icon,
            status = vehicle.status.name,
            widthDp = widthDp,
            heightDp = heightDp
        ) { descriptor ->
            // Update marker icon on main thread
            descriptor?.let {
                marker.setIcon(it)
            }
        }
    }
    
    /**
     * Focus on a specific vehicle with smooth animation
     */
    fun focusVehicle(vehicleId: String) {
        val marker = currentMarkers[vehicleId]
        marker?.let {
            val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newLatLngZoom(
                it.position, 
                15f
            )
            googleMap.animateCamera(cameraUpdate, 1000, null)
            Log.d(TAG, "Focused on vehicle: $vehicleId")
        }
    }
    
    /**
     * Get marker for a specific vehicle ID
     */
    fun getMarkerForVehicle(vehicleId: String): Marker? {
        return currentMarkers[vehicleId]
    }
    
    /**
     * Handle marker click events
     */
    fun onMarkerClick(marker: Marker): Boolean {
        val cluster = marker.tag as? VehicleCluster
        if (cluster != null) {
            // Cluster marker clicked - break cluster
            val clusterId = "cluster_${cluster.centerLat}_${cluster.centerLng}"
            breakCluster(clusterId)
            Log.d(TAG, "Cluster marker clicked: ${cluster.count} vehicles")
            return true
        }
        
        return false
    }
    

    
    /**
     * Break cluster and show individual vehicles
     */
    fun breakCluster(clusterId: String) {
        Log.d(TAG, "🎯 Breaking cluster: $clusterId")
        val cluster = currentMarkers[clusterId]
        cluster?.let { marker ->
            // Find the cluster data
            val clusterData = marker.tag as? VehicleCluster
            clusterData?.let { cluster ->
                Log.d(TAG, "Breaking cluster with ${cluster.count} vehicles")
                
                // Remove the cluster marker
                marker.remove()
                currentMarkers.remove(clusterId)
                
                // Add individual vehicle markers
                for (vehicle in cluster.vehicles) {
                    val vehicleMarker = createVehicleMarkerOptions(vehicle, hideBottomCallout = false)
                    val newMarker = googleMap.addMarker(vehicleMarker)
                    newMarker?.let { marker ->
                        marker.tag = vehicle
                        currentMarkers[vehicle.id] = marker
                    }
                }
                
                // Animate camera to show all vehicles in the cluster
                val bounds = com.google.android.gms.maps.model.LatLngBounds.Builder()
                for (vehicle in cluster.vehicles) {
                    bounds.include(com.google.android.gms.maps.model.LatLng(vehicle.latitude, vehicle.longitude))
                }
                
                val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newLatLngBounds(
                    bounds.build(), 
                    100 // padding
                )
                googleMap.animateCamera(cameraUpdate, 1000, null)
            }
        }
    }

    /**
     * Get performance metrics - simplified
     */
    fun getPerformanceMetrics(): Map<String, Any> {
        return mapOf(
            "markerCount" to currentMarkers.size,
            "timestamp" to System.currentTimeMillis()
        )
    }

    /**
     * Get zoom tier configuration - simplified
     */
    fun getZoomTierConfiguration(): Map<String, Any> {
        return mapOf(
            "currentZoom" to googleMap.cameraPosition.zoom,
            "markersVisible" to currentMarkers.size
        )
    }
    
    /**
     * Set marker visibility - show only selected vehicle
     */
    fun setMarkerVisibility(selectedVehicleId: String, showOnlySelected: Boolean) {
        this.selectedVehicleId = if (showOnlySelected) selectedVehicleId else null
        this.isShowingOnlySelected = showOnlySelected
        
        for ((vehicleId, marker) in currentMarkers) {
            if (showOnlySelected) {
                marker.isVisible = (vehicleId == selectedVehicleId)
            } else {
                marker.isVisible = true
            }
            
            // Update callout visibility based on selection state
            val vehicle = marker.tag as? Vehicle
            if (vehicle != null) {
                val shouldHideCallout = this.selectedVehicleId != null && vehicle.id == this.selectedVehicleId
                marker.title = if (shouldHideCallout) "" else vehicle.name
                marker.snippet = if (shouldHideCallout) "" else vehicle.status.name.lowercase().replaceFirstChar { it.uppercase() }
            }
        }
        Log.d(TAG, "Set marker visibility - showOnlySelected: $showOnlySelected, selectedVehicleId: $selectedVehicleId")
    }

    /**
     * Show all markers
     */
    fun showAllMarkers() {
        // Reset selection state
        this.selectedVehicleId = null
        this.isShowingOnlySelected = false
        
        for (marker in currentMarkers.values) {
            marker.isVisible = true
            
            // Restore callouts for all markers when no vehicle is selected
            val vehicle = marker.tag as? Vehicle
            if (vehicle != null) {
                marker.title = vehicle.name
                marker.snippet = vehicle.status.name.lowercase().replaceFirstChar { it.uppercase() }
            }
        }
        Log.d(TAG, "Showing all markers with callouts restored")
    }

    /**
     * Get current selected vehicle ID for persistence
     */
    fun getSelectedVehicleId(): String? {
        return selectedVehicleId
    }

    /**
     * Trigger live tracking animations when data changes
     * Note: Animation handling is now done by EnhancedMovementManager
     */
    fun triggerLiveTrackingAnimations(vehicles: List<Vehicle>) {
        // Enhanced movement manager handles all animations automatically
        // This method is kept for API compatibility but no longer needed
        Log.d(TAG, "📍 Live tracking delegated to EnhancedMovementManager for ${vehicles.size} vehicles")
    }

    /**
     * Create ring visualization for testing
     */
    private fun createRingVisualization(center: LatLng) {
        if (!showRingVisualization) return
        
        // Remove existing rings
        innerRingCircle?.remove()
        outerRingCircle?.remove()
        
        // Inner ring (70px margin)
        val projection = googleMap.projection
        val dm = context.resources.displayMetrics
        val screenWidth = dm.widthPixels
        val screenHeight = dm.heightPixels
        
        // Calculate radius in meters for inner ring (reduced radius for better visibility)
        val innerRadiusPx = minOf(screenWidth, screenHeight) / 2 - 120
        val innerRadiusMeters = projection.toScreenLocation(center).let { centerPt ->
            val edgePt = android.graphics.Point(centerPt.x + innerRadiusPx, centerPt.y)
            val edgeLatLng = projection.fromScreenLocation(edgePt)
            val results = FloatArray(1)
            android.location.Location.distanceBetween(
                center.latitude, center.longitude,
                edgeLatLng.latitude, edgeLatLng.longitude,
                results
            )
            results[0]
        }
        
        // Outer ring (full screen)
        val outerRadiusPx = minOf(screenWidth, screenHeight) / 2
        val outerRadiusMeters = projection.toScreenLocation(center).let { centerPt ->
            val edgePt = android.graphics.Point(centerPt.x + outerRadiusPx, centerPt.y)
            val edgeLatLng = projection.fromScreenLocation(edgePt)
            val results = FloatArray(1)
            android.location.Location.distanceBetween(
                center.latitude, center.longitude,
                edgeLatLng.latitude, edgeLatLng.longitude,
                results
            )
            results[0]
        }
        
        // Create inner ring circle
        innerRingCircle = googleMap.addCircle(
            com.google.android.gms.maps.model.CircleOptions()
                .center(center)
                .radius(innerRadiusMeters.toDouble())
                .strokeColor(0x80FF0000.toInt()) // Semi-transparent red
                .strokeWidth(3f)
                .fillColor(0x00000000.toInt()) // No background color (transparent)
        )
        
        // Create outer ring circle
        outerRingCircle = googleMap.addCircle(
            com.google.android.gms.maps.model.CircleOptions()
                .center(center)
                .radius(outerRadiusMeters.toDouble())
                .strokeColor(0x8000FF00.toInt()) // Semi-transparent green
                .strokeWidth(3f)
                .fillColor(0x00000000.toInt()) // No background color (transparent)
        )
        
        Log.d(TAG, "Created ring visualization - Inner: ${innerRadiusMeters}m, Outer: ${outerRadiusMeters}m")
    }

    /**
     * Parse latestPositions string into list of LatLng coordinates
     * Format: "lat1/lng1;lat2/lng2;lat3/lng3..."
     */
    private fun parseLatestPositions(latestPositions: String): List<LatLng> {
        if (latestPositions.isBlank()) return emptyList()
        
        return try {
            latestPositions.split(";").mapNotNull { position ->
                val parts = position.split("/")
                if (parts.size == 2) {
                    val lat = parts[0].toDoubleOrNull()
                    val lng = parts[1].toDoubleOrNull()
                    if (lat != null && lng != null) {
                        LatLng(lat, lng)
                    } else null
                } else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing latestPositions: $latestPositions", e)
            emptyList()
        }
    }




    /**
     * Clean up resources
     */
    fun cleanup() {
        scope.cancel()
        enhancedMovementManager.cleanup()
        vehicleIconCache.cleanup()
        currentMarkers.values.forEach { it.remove() }
        currentMarkers.clear()
        isolatedMarkers.clear()
        markerOptions.clear()

        // Clean up ring visualization
        innerRingCircle?.remove()
        outerRingCircle?.remove()
        innerRingCircle = null
        outerRingCircle = null


        Log.d(TAG, "NativeClusterManager cleaned up")
    }

    /**
     * Isolate a single marker by hiding all others
     */
    fun isolateMarker(vehicleId: String) {
        Log.d(TAG, "🎯 Isolating marker for vehicle: $vehicleId")
        
        // Set selected vehicle in enhanced movement manager
        enhancedMovementManager.setSelectedVehicle(vehicleId)
        selectedVehicleId = vehicleId
        isShowingOnlySelected = true
        
        // Hide all markers except the selected one (don't remove them)
        for ((id, marker) in currentMarkers) {
            marker.isVisible = (id == vehicleId)
        }
        
        Log.d(TAG, "✅ Isolated marker: $vehicleId (${currentMarkers.size} total markers, only selected visible)")
    }

    /**
     * Restore all markers after isolation
     */
    fun restoreMarkers() {
        Log.d(TAG, "🔄 Restoring all markers")
        
        // Clear selected vehicle in enhanced movement manager (this will clear polylines)
        enhancedMovementManager.setSelectedVehicle(null)
        selectedVehicleId = null
        isShowingOnlySelected = false
        
        // Animate camera to DETAILED zoom level (closed view)
        animateCameraToDetailedView()
        
        // Show all markers (they were just hidden, not removed)
        for (marker in currentMarkers.values) {
            marker.isVisible = true
        }
        
        Log.d(TAG, "✅ Restored all ${currentMarkers.size} markers to visible state")
    }

    /**
     * Animate camera to DETAILED zoom level (closed view) when vehicle is deselected
     */
    private fun animateCameraToDetailedView() {
        val currentCameraPosition = googleMap.cameraPosition
        val detailedZoom = MEDIUM_VIEW_MAX + 2f // 13.0f for good individual vehicle view
        
        if (currentCameraPosition.zoom < detailedZoom) {
            val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newCameraPosition(
                com.google.android.gms.maps.model.CameraPosition.builder()
                    .target(currentCameraPosition.target)
                    .zoom(detailedZoom)
                    .bearing(currentCameraPosition.bearing)
                    .tilt(currentCameraPosition.tilt)
                    .build()
            )
            
            googleMap.animateCamera(cameraUpdate, 1500, object : com.google.android.gms.maps.GoogleMap.CancelableCallback {
                override fun onFinish() {
                    Log.d(TAG, "🎥 Camera animated to detailed view (zoom: $detailedZoom)")
                    // Update zoom tier after camera animation
                    enhancedMovementManager.onZoomChanged(detailedZoom)
                }
                override fun onCancel() {
                    Log.d(TAG, "🎥 Camera animation to detailed view was cancelled")
                }
            })
        }
    }

    /**
     * Add incremental updates for Android
     */
    fun updateVehiclePositions(vehicleUpdates: Map<String, Pair<Double, Double>>) {
        scope.launch {
            for ((vehicleId, newPosition) in vehicleUpdates) {
                val marker = currentMarkers[vehicleId]
                marker?.let {
                    // Smooth position update instead of recreation
                    val animator = ValueAnimator.ofFloat(0f, 1f)
                    animator.duration = 300
                    animator.addUpdateListener { animation ->
                        val fraction = animation.animatedFraction
                        val currentLat = it.position.latitude
                        val currentLng = it.position.longitude
                        val newLat = currentLat + (newPosition.first - currentLat) * fraction
                        val newLng = currentLng + (newPosition.second - currentLng) * fraction
                        it.position = LatLng(newLat, newLng)
                    }
                    animator.start()
                }
            }
        }
    }

    // Add the helper method for updating cluster markers
    private fun updateClusterMarkers(clusters: List<VehicleCluster>) {
        // Remove old cluster markers
        val oldClusterMarkers = currentMarkers.filterKeys { it.startsWith("cluster_") }
        for ((clusterId, marker) in oldClusterMarkers) {
            if (marker.tag is VehicleCluster) {
                marker.remove()
                currentMarkers.remove(clusterId)
                markerOptions.remove(clusterId)
            }
        }
        
        // Add new cluster markers
        for (cluster in clusters) {
            if (cluster.count > 1) {
                val clusterIcon = createClusterMarker(cluster)
                val options = MarkerOptions()
                    .position(cluster.centerLatLng)
                    .icon(clusterIcon)
                    .title("${cluster.count} vehicles")
                    .snippet(cluster.vehicles.joinToString(", ") { it.numberPlate })
                    .anchor(0.5f, 0.5f)
                
                val marker = googleMap.addMarker(options)
                val clusterId = "cluster_${cluster.centerLat}_${cluster.centerLng}"
                if (marker != null) {
                    marker.tag = cluster
                    currentMarkers[clusterId] = marker
                    markerOptions[clusterId] = options
                    Log.d(TAG, "✅ Added cluster with ${cluster.count} vehicles")
                }
            }
        }
    }

    /**
     * Handle zoom level changes - stop animations when in cluster mode
     */
    fun onZoomChanged(newZoom: Float) {
        val zoomTier = getZoomTier(newZoom)
        currentZoomTier = zoomTier
        
        Log.d(TAG, "🗺️ ClusterManager: Zoom changed to $newZoom - Tier: $zoomTier")
        
        // Animation management is now handled by EnhancedMovementManager via onZoomChanged
        if (zoomTier == ZoomTier.CLUSTERS) {
            Log.d(TAG, "🛑 ClusterManager: Cluster mode activated - animations managed by EnhancedMovementManager")
        }
        
        // Also notify the enhanced movement manager
        enhancedMovementManager.onZoomChanged(newZoom)
    }
    
    /**
     * Determine zoom tier based on zoom level
     */
    private fun getZoomTier(zoom: Float): ZoomTier {
        return when {
            zoom <= CLOSE_VIEW_MAX -> ZoomTier.CLUSTERS  // Cluster at FAR_VIEW, MEDIUM_VIEW, and CLOSE_VIEW (0-14)
            else -> ZoomTier.INDIVIDUAL  // Individual vehicles from DETAILED_VIEW onwards (14+)
        }
    }
    

    // Public wrapper to hide any active callouts
    fun dismissAllCallouts() {
        hideAllCallouts()
    }
}
