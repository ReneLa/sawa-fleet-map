package expo.modules.sawafleetmap

import android.util.Log
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.gms.maps.GoogleMap
import kotlinx.coroutines.*
import kotlin.math.*

/**
 * Smart Trail Management System - Native Android Implementation
 * Handles trail coordination, persistence, and intelligent movement prediction
 */
class SmartTrailManager(
    private val googleMap: GoogleMap
) {
    companion object {
        private const val TAG = "SmartTrailManager"
        private const val MAX_TRAIL_ROUNDS = 4
        private const val MOVEMENT_THRESHOLD_METERS = 5.0 // 5 meters minimum movement
        private const val PREDICTION_POINTS = 8
        private const val TRAIL_POLYLINE_WIDTH = 6f
        private const val TRAIL_ALPHA = 0.7f
        private const val MAX_RECENT_TRAILS_TO_SHOW = 2 // Show only the last 2 trail rounds to avoid crossing
        
        // Configuration Flags
        private const val ENABLE_POLYLINE_DRAWING = false // Set to true to enable polyline drawing (paused by default)
    }

    data class TrailRound(
        val timestamp: Long,
        val coordinates: List<LatLng>,
        val movementSignificance: MovementSignificance,
        val averageSpeed: Float = 0f,
        val averageHeading: Float = 0f
    )

    enum class MovementSignificance {
        NONE, LOW, MEDIUM, HIGH
    }

    data class SmartTrailData(
        val rounds: MutableList<TrailRound> = mutableListOf(),
        var currentRoundIndex: Int = 0,
        var lastSignificantMovement: Long = 0,
        var movementConfidence: Float = 0f,
        var predictedPath: List<LatLng> = emptyList()
    )

    data class MovementPrediction(
        val waypoints: List<LatLng>,
        val confidence: Float,
        val duration: Long,
        val pattern: MovementPattern
    )

    enum class MovementPattern {
        STATIONARY, LINEAR, CURVED, ERRATIC, ROUTINE
    }

    private val vehicleTrailData = mutableMapOf<String, SmartTrailData>()
    private val activeTrailPolylines = mutableMapOf<String, Polyline>()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    /**
     * Add new trail data for a vehicle with smart diffing
     */
    fun addTrailData(
        vehicleId: String,
        newTrail: List<LatLng>,
        vehicleSpeed: Float = 0f,
        vehicleHeading: Float = 0f
    ): TrailProcessingResult {
        val trailData = vehicleTrailData.getOrPut(vehicleId) { SmartTrailData() }
        val currentTime = System.currentTimeMillis()

        // Get the most recent round for comparison
        val lastRound = if (trailData.rounds.isNotEmpty()) {
            trailData.rounds.last()
        } else null

        // Perform smart diffing
        val diffResult = performSmartDiff(lastRound?.coordinates ?: emptyList(), newTrail)
        
        if (diffResult.hasSignificantChange) {
            // Create new trail round
            val movementSignificance = calculateMovementSignificance(diffResult, vehicleSpeed)
            val newRound = TrailRound(
                timestamp = currentTime,
                coordinates = newTrail,
                movementSignificance = movementSignificance,
                averageSpeed = vehicleSpeed,
                averageHeading = vehicleHeading
            )

            // Add to rounds with rotation - keep only the most recent MAX_TRAIL_ROUNDS entries
            if (trailData.rounds.size >= MAX_TRAIL_ROUNDS) {
                trailData.rounds.removeAt(0) // Remove oldest
                Log.d(TAG, "✂️ Removed oldest trail entry for $vehicleId, keeping latest $MAX_TRAIL_ROUNDS rounds")
            }
            trailData.rounds.add(newRound)
            
            // Ensure we never exceed the maximum to prevent memory accumulation
            while (trailData.rounds.size > MAX_TRAIL_ROUNDS) {
                trailData.rounds.removeAt(0)
                Log.d(TAG, "⚠️ Emergency trim: removed excess trail entry for $vehicleId")
            }

            if (movementSignificance != MovementSignificance.NONE) {
                trailData.lastSignificantMovement = currentTime
            }

            // Update movement confidence
            updateMovementConfidence(trailData)

            // Generate prediction if we have enough data
            if (trailData.rounds.size >= 2) {
                trailData.predictedPath = generateMovementPrediction(trailData).waypoints
            }

            Log.d(TAG, "Added trail round for $vehicleId - Significance: $movementSignificance, Confidence: ${trailData.movementConfidence}")

            return TrailProcessingResult(
                hasNewData = true,
                changedCoordinates = diffResult.changedCoordinates,
                movementSignificance = movementSignificance,
                predictedPath = trailData.predictedPath
            )
        }

        return TrailProcessingResult(hasNewData = false)
    }

    /**
     * Perform smart coordinate diffing
     */
    private fun performSmartDiff(
        previousTrail: List<LatLng>,
        newTrail: List<LatLng>
    ): TrailDiffResult {
        if (previousTrail.isEmpty()) {
            return TrailDiffResult(
                hasSignificantChange = newTrail.isNotEmpty(),
                changedCoordinates = newTrail,
                unchangedCoordinates = emptyList(),
                totalMovementDistance = 0.0
            )
        }

        val changedCoords = mutableListOf<LatLng>()
        val unchangedCoords = mutableListOf<LatLng>()
        var totalMovement = 0.0

        for (newCoord in newTrail) {
            val closestDistance = previousTrail.minOfOrNull { prevCoord ->
                calculateDistance(prevCoord, newCoord)
            } ?: Double.MAX_VALUE

            if (closestDistance > MOVEMENT_THRESHOLD_METERS) {
                changedCoords.add(newCoord)
                totalMovement += closestDistance
            } else {
                unchangedCoords.add(newCoord)
            }
        }

        return TrailDiffResult(
            hasSignificantChange = changedCoords.isNotEmpty() && totalMovement > MOVEMENT_THRESHOLD_METERS,
            changedCoordinates = changedCoords,
            unchangedCoordinates = unchangedCoords,
            totalMovementDistance = totalMovement
        )
    }

    /**
     * Calculate movement significance based on various factors
     */
    private fun calculateMovementSignificance(
        diffResult: TrailDiffResult,
        vehicleSpeed: Float
    ): MovementSignificance {
        val movementDistance = diffResult.totalMovementDistance
        val changeRatio = diffResult.changedCoordinates.size.toFloat() / 
                         (diffResult.changedCoordinates.size + diffResult.unchangedCoordinates.size)

        return when {
            movementDistance < MOVEMENT_THRESHOLD_METERS -> MovementSignificance.NONE
            movementDistance > 50 || vehicleSpeed > 30 -> MovementSignificance.HIGH
            movementDistance > 20 || vehicleSpeed > 15 -> MovementSignificance.MEDIUM
            movementDistance > MOVEMENT_THRESHOLD_METERS || changeRatio > 0.3 -> MovementSignificance.LOW
            else -> MovementSignificance.NONE
        }
    }

    /**
     * Update movement confidence based on historical data
     */
    private fun updateMovementConfidence(trailData: SmartTrailData) {
        val recentRounds = trailData.rounds.takeLast(3)
        if (recentRounds.size < 2) {
            trailData.movementConfidence = 0.1f
            return
        }

        val significantRounds = recentRounds.count { 
            it.movementSignificance != MovementSignificance.NONE 
        }
        val consistencyFactor = significantRounds.toFloat() / recentRounds.size
        val timeFactor = calculateTimeFactor(recentRounds)
        
        trailData.movementConfidence = (consistencyFactor * 0.7f + timeFactor * 0.3f).coerceIn(0f, 1f)
    }

    /**
     * Calculate time-based confidence factor
     */
    private fun calculateTimeFactor(rounds: List<TrailRound>): Float {
        if (rounds.size < 2) return 0f
        
        val timeDiffs = rounds.zipWithNext { a, b -> b.timestamp - a.timestamp }
        val avgTimeDiff = timeDiffs.average()
        
        // Higher confidence for consistent timing (6-10 seconds is optimal)
        return when {
            avgTimeDiff in 5000.0..12000.0 -> 1f // 5-12 seconds
            avgTimeDiff in 3000.0..15000.0 -> 0.8f // 3-15 seconds
            avgTimeDiff < 20000.0 -> 0.6f // Less than 20 seconds
            else -> 0.3f // Very irregular timing
        }
    }

    /**
     * Generate intelligent movement prediction
     */
    fun generateMovementPrediction(trailData: SmartTrailData): MovementPrediction {
        if (trailData.rounds.size < 2) {
            return MovementPrediction(
                waypoints = emptyList(),
                confidence = 0f,
                duration = 0L,
                pattern = MovementPattern.STATIONARY
            )
        }

        val recentRounds = trailData.rounds.takeLast(3)
        val movementPattern = analyzeMovementPattern(recentRounds)
        val baseWaypoints = when (movementPattern) {
            MovementPattern.LINEAR -> generateLinearPrediction(recentRounds)
            MovementPattern.CURVED -> generateCurvedPrediction(recentRounds)
            MovementPattern.ROUTINE -> generateRoutinePrediction(recentRounds)
            else -> generateBasicPrediction(recentRounds)
        }

        val smoothedWaypoints = smoothPredictionPath(baseWaypoints)
        val duration = calculatePredictionDuration(smoothedWaypoints, trailData.rounds.last().averageSpeed)

        return MovementPrediction(
            waypoints = smoothedWaypoints.take(PREDICTION_POINTS),
            confidence = trailData.movementConfidence,
            duration = duration,
            pattern = movementPattern
        )
    }

    /**
     * Analyze movement pattern from recent rounds
     */
    private fun analyzeMovementPattern(rounds: List<TrailRound>): MovementPattern {
        if (rounds.size < 2) return MovementPattern.STATIONARY

        val speeds = rounds.map { it.averageSpeed }
        val headings = rounds.map { it.averageHeading }
        
        val speedVariation = calculateVariation(speeds)
        val headingVariation = calculateVariation(headings)
        
        return when {
            speeds.all { it < 5f } -> MovementPattern.STATIONARY
            headingVariation < 15f && speedVariation < 10f -> MovementPattern.LINEAR
            headingVariation < 45f -> MovementPattern.CURVED
            speedVariation > 20f || headingVariation > 60f -> MovementPattern.ERRATIC
            else -> MovementPattern.ROUTINE
        }
    }

    /**
     * Generate linear movement prediction
     */
    private fun generateLinearPrediction(rounds: List<TrailRound>): List<LatLng> {
        val lastRound = rounds.last()
        val secondLastRound = rounds[rounds.size - 2]
        
        val lastPos = lastRound.coordinates.lastOrNull() ?: return emptyList()
        val prevPos = secondLastRound.coordinates.lastOrNull() ?: return emptyList()
        
        val deltaLat = lastPos.latitude - prevPos.latitude
        val deltaLng = lastPos.longitude - prevPos.longitude
        
        val waypoints = mutableListOf<LatLng>()
        for (i in 1..PREDICTION_POINTS) {
            val factor = i * 0.3 // Predict 30% step forward each time
            waypoints.add(LatLng(
                lastPos.latitude + deltaLat * factor,
                lastPos.longitude + deltaLng * factor
            ))
        }
        
        return waypoints
    }

    /**
     * Generate curved movement prediction using bezier interpolation
     */
    private fun generateCurvedPrediction(rounds: List<TrailRound>): List<LatLng> {
        if (rounds.size < 3) return generateLinearPrediction(rounds)
        
        val controlPoints = rounds.takeLast(3).map { round ->
            round.coordinates.lastOrNull() ?: return generateLinearPrediction(rounds)
        }
        
        val waypoints = mutableListOf<LatLng>()
        for (i in 1..PREDICTION_POINTS) {
            val t = i.toFloat() / PREDICTION_POINTS
            val point = calculateBezierPoint(controlPoints, t)
            waypoints.add(point)
        }
        
        return waypoints
    }

    /**
     * Draw trail polyline for selected vehicle (only one at a time)
     * FIXED: Only draw the most recent trail data to avoid crossing polylines
     * PAUSED: Controlled by ENABLE_POLYLINE_DRAWING flag (default: false)
     */
    fun drawTrailPolyline(vehicleId: String, isSelected: Boolean) {
        // Check if polyline drawing is enabled
        if (!ENABLE_POLYLINE_DRAWING) {
            Log.d(TAG, "⏸️ Polyline drawing is paused (ENABLE_POLYLINE_DRAWING = false)")
            return
        }
        
        if (isSelected) {
            // Clear ALL existing polylines first (ensure only one vehicle has a polyline)
            clearAllPolylines()
            
            val trailData = vehicleTrailData[vehicleId] ?: return
            if (trailData.rounds.isEmpty()) return
            
            // FIXED: Only use the most recent trail round to avoid crossing polylines
            // This prevents the issue where old trail data creates confusing crossing patterns
            val recentCoordinates = trailData.rounds.lastOrNull()?.coordinates ?: return
            
            if (recentCoordinates.size < 2) return
            
            // Create smooth gradient polyline with rounded edges
            val polylineOptions = PolylineOptions()
                .addAll(recentCoordinates)
                .width(TRAIL_POLYLINE_WIDTH)
                .color(android.graphics.Color.argb(
                    (255 * TRAIL_ALPHA).toInt(),
                    66, 165, 245  // Material Blue
                ))
                .geodesic(true)
                .startCap(com.google.android.gms.maps.model.RoundCap()) // Rounded start cap
                .endCap(com.google.android.gms.maps.model.RoundCap()) // Rounded end cap
                .jointType(com.google.android.gms.maps.model.JointType.ROUND) // Rounded joints for smooth curves
            
            val polyline = googleMap.addPolyline(polylineOptions)
            activeTrailPolylines[vehicleId] = polyline
            
            Log.d(TAG, "✅ Drew trail polyline for selected vehicle $vehicleId with ${recentCoordinates.size} points (most recent trail only - no crossing polylines)")
        } else {
            // Remove polyline for this specific vehicle
            activeTrailPolylines[vehicleId]?.remove()
            activeTrailPolylines.remove(vehicleId)
            Log.d(TAG, "❌ Removed trail polyline for deselected vehicle $vehicleId")
        }
    }

    /**
     * Update trail polyline dynamically as new data comes in (only for selected vehicle)
     * FIXED: Only show the most recent trail data to avoid crossing polylines
     * PAUSED: Controlled by ENABLE_POLYLINE_DRAWING flag (default: false)
     */
    fun updateTrailPolyline(vehicleId: String) {
        // Check if polyline drawing is enabled
        if (!ENABLE_POLYLINE_DRAWING) {
            return // Silently skip if polyline drawing is paused
        }
        
        // Only update if this vehicle currently has a polyline (i.e., is selected)
        val existingPolyline = activeTrailPolylines[vehicleId] ?: return
        val trailData = vehicleTrailData[vehicleId] ?: return
        
        if (trailData.rounds.isEmpty()) return
        
        // FIXED: Only use the most recent trail round to avoid crossing polylines
        val recentCoordinates = trailData.rounds.lastOrNull()?.coordinates ?: return
        
        // Remove old polyline and create new one
        existingPolyline.remove()
        
        if (recentCoordinates.size >= 2) {
            val polylineOptions = PolylineOptions()
                .addAll(recentCoordinates)
                .width(TRAIL_POLYLINE_WIDTH)
                .color(android.graphics.Color.argb(
                    (255 * TRAIL_ALPHA).toInt(),
                    66, 165, 245
                ))
                .geodesic(true)
                .startCap(com.google.android.gms.maps.model.RoundCap()) // Rounded start cap
                .endCap(com.google.android.gms.maps.model.RoundCap()) // Rounded end cap
                .jointType(com.google.android.gms.maps.model.JointType.ROUND) // Rounded joints for smooth curves
            
            val newPolyline = googleMap.addPolyline(polylineOptions)
            activeTrailPolylines[vehicleId] = newPolyline
            
            Log.d(TAG, "🔄 Updated trail polyline for selected vehicle $vehicleId with ${recentCoordinates.size} points (most recent trail only)")
        } else {
            activeTrailPolylines.remove(vehicleId)
            Log.d(TAG, "❌ Removed trail polyline for $vehicleId (insufficient coordinates)")
        }
    }

    /**
     * Get smart trail data for a vehicle
     */
    fun getTrailData(vehicleId: String): SmartTrailData? {
        return vehicleTrailData[vehicleId]
    }

    /**
     * Clear all polylines (used when switching selected vehicle)
     */
    private fun clearAllPolylines() {
        activeTrailPolylines.values.forEach { it.remove() }
        activeTrailPolylines.clear()
        Log.d(TAG, "🧹 Cleared all trail polylines")
    }

    /**
     * Clear all trail data and polylines
     */
    fun clearAllTrails() {
        clearAllPolylines()
        vehicleTrailData.clear()
        Log.d(TAG, "🧹 Cleared all trail data and polylines")
    }

    /**
     * Clear trail for specific vehicle
     */
    fun clearVehicleTrail(vehicleId: String) {
        activeTrailPolylines[vehicleId]?.remove()
        activeTrailPolylines.remove(vehicleId)
        vehicleTrailData.remove(vehicleId)
        Log.d(TAG, "🧹 Cleared trail data and polyline for vehicle: $vehicleId")
    }
    
    /**
     * Clear only the polyline when vehicle is deselected (keep trail data for movement)
     * This ensures trail data is preserved for smooth vehicle movement animations
     */
    fun clearPolylineOnDeselection(vehicleId: String) {
        // Remove only the polyline visualization, keep trail data for movement
        activeTrailPolylines[vehicleId]?.remove()
        activeTrailPolylines.remove(vehicleId)
        
        Log.d(TAG, "🧹 Hidden polyline on deselection for vehicle: $vehicleId (trail data kept for movement)")
    }
    
    /**
     * Keep only the most recent trail entries (limit to MAX_TRAIL_ROUNDS)
     * This ensures we don't accumulate too much historical data
     */
    fun trimTrailHistory(vehicleId: String) {
        val trailData = vehicleTrailData[vehicleId] ?: return
        
        if (trailData.rounds.size > MAX_TRAIL_ROUNDS) {
            // Keep only the most recent MAX_TRAIL_ROUNDS entries
            val excessCount = trailData.rounds.size - MAX_TRAIL_ROUNDS
            repeat(excessCount) {
                trailData.rounds.removeAt(0)
            }
            
            Log.d(TAG, "✂️ Trimmed $excessCount old trail entries for vehicle: $vehicleId, kept latest ${trailData.rounds.size}")
        }
    }
    
    /**
     * Automatically trim trails for all vehicles to prevent memory accumulation
     * Call this periodically or when memory usage is high
     */
    fun trimAllVehicleTrails() {
        vehicleTrailData.keys.forEach { vehicleId ->
            trimTrailHistory(vehicleId)
        }
        Log.d(TAG, "🧹 Trimmed trail history for all ${vehicleTrailData.size} vehicles")
    }
    
    /**
     * Clear old trails that haven't been updated in a while
     * This helps prevent memory leaks for vehicles that are no longer active
     */
    fun clearStaleTrails(olderThanMillis: Long = 300000L) { // 5 minutes default
        val currentTime = System.currentTimeMillis()
        val cutoffTime = currentTime - olderThanMillis
        
        val staleVehicles = vehicleTrailData.filter { (_, trailData) ->
            trailData.lastSignificantMovement < cutoffTime
        }
        
        staleVehicles.keys.forEach { vehicleId ->
            // Clear trail data for stale vehicle
            vehicleTrailData.remove(vehicleId)
            // Also clear any active polyline
            activeTrailPolylines[vehicleId]?.remove()
            activeTrailPolylines.remove(vehicleId)
        }
        
        if (staleVehicles.isNotEmpty()) {
            Log.d(TAG, "🧹 Cleared stale trail data for ${staleVehicles.size} vehicles older than ${olderThanMillis}ms")
        }
    }

    /**
     * Cleanup resources
     */
    fun cleanup() {
        scope.cancel()
        clearAllTrails()
    }

    // Helper functions
    private fun calculateDistance(point1: LatLng, point2: LatLng): Double {
        val R = 6371000.0 // Earth's radius in meters
        val dLat = Math.toRadians(point2.latitude - point1.latitude)
        val dLng = Math.toRadians(point2.longitude - point1.longitude)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(point1.latitude)) * cos(Math.toRadians(point2.latitude)) *
                sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return R * c
    }

    private fun calculateVariation(values: List<Float>): Float {
        if (values.size < 2) return 0f
        val mean = values.average().toFloat()
        val variance = values.map { (it - mean) * (it - mean) }.average().toFloat()
        return sqrt(variance)
    }

    private fun generateBasicPrediction(rounds: List<TrailRound>): List<LatLng> {
        return generateLinearPrediction(rounds)
    }

    private fun generateRoutinePrediction(rounds: List<TrailRound>): List<LatLng> {
        // For routine patterns, use weighted combination of recent movements
        return generateLinearPrediction(rounds)
    }

    private fun smoothPredictionPath(waypoints: List<LatLng>): List<LatLng> {
        if (waypoints.size < 3) return waypoints
        
        val smoothed = mutableListOf<LatLng>()
        smoothed.add(waypoints.first())
        
        for (i in 1 until waypoints.size - 1) {
            val prev = waypoints[i - 1]
            val current = waypoints[i]
            val next = waypoints[i + 1]
            
            val smoothedLat = (prev.latitude + 2 * current.latitude + next.latitude) / 4
            val smoothedLng = (prev.longitude + 2 * current.longitude + next.longitude) / 4
            
            smoothed.add(LatLng(smoothedLat, smoothedLng))
        }
        
        smoothed.add(waypoints.last())
        return smoothed
    }

    private fun calculateBezierPoint(controlPoints: List<LatLng>, t: Float): LatLng {
        if (controlPoints.size != 3) throw IllegalArgumentException("Need exactly 3 control points")
        
        val u = 1 - t
        val tt = t * t
        val uu = u * u
        
        val lat = uu * controlPoints[0].latitude + 
                  2 * u * t * controlPoints[1].latitude + 
                  tt * controlPoints[2].latitude
        val lng = uu * controlPoints[0].longitude + 
                  2 * u * t * controlPoints[1].longitude + 
                  tt * controlPoints[2].longitude
        
        return LatLng(lat, lng)
    }

    private fun calculatePredictionDuration(waypoints: List<LatLng>, averageSpeed: Float): Long {
        if (waypoints.size < 2 || averageSpeed <= 0) return 6000L // Default 6 seconds
        
        var totalDistance = 0.0
        for (i in 1 until waypoints.size) {
            totalDistance += calculateDistance(waypoints[i - 1], waypoints[i])
        }
        
        // Convert speed from km/h to m/s and calculate time
        val speedMs = averageSpeed * 1000 / 3600
        val duration = (totalDistance / speedMs * 1000).toLong()
        
        return duration.coerceIn(2000L, 10000L) // 2-10 seconds
    }

    // Data classes for results
    data class TrailDiffResult(
        val hasSignificantChange: Boolean,
        val changedCoordinates: List<LatLng>,
        val unchangedCoordinates: List<LatLng>,
        val totalMovementDistance: Double
    )

    data class TrailProcessingResult(
        val hasNewData: Boolean,
        val changedCoordinates: List<LatLng> = emptyList(),
        val movementSignificance: MovementSignificance = MovementSignificance.NONE,
        val predictedPath: List<LatLng> = emptyList()
    )
}
