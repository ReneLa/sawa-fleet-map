package expo.modules.sawafleetmap

import com.google.android.gms.maps.model.LatLng
import kotlin.math.*

/**
 * Polyline Optimizer - Douglas-Peucker algorithm for line simplification
 * 
 * Reduces polyline points while maintaining visual accuracy
 * Essential for low-end devices, beneficial for all devices
 */
object PolylineOptimizer {
    
    /**
     * Simplify polyline using Douglas-Peucker algorithm
     * 
     * @param points Original points
     * @param tolerance Distance tolerance (higher = more aggressive simplification)
     * @param maxPoints Maximum points to keep
     * @return Simplified points list
     */
    fun simplify(
        points: List<LatLng>,
        tolerance: Double,
        maxPoints: Int
    ): List<LatLng> {
        if (points.size <= 2) return points
        
        // Step 1: Douglas-Peucker simplification
        val simplified = douglasPeucker(points, tolerance)
        
        // Step 2: If still too many points, downsample uniformly
        return if (simplified.size > maxPoints) {
            downsampleUniformly(simplified, maxPoints)
        } else {
            simplified
        }
    }
    
    /**
     * Douglas-Peucker algorithm implementation
     * Recursively removes points that deviate less than tolerance from the line
     */
    private fun douglasPeucker(points: List<LatLng>, tolerance: Double): List<LatLng> {
        if (points.size <= 2) return points
        
        // Find point with maximum distance from line between first and last
        var maxDistance = 0.0
        var maxIndex = 0
        
        val first = points.first()
        val last = points.last()
        
        for (i in 1 until points.size - 1) {
            val distance = perpendicularDistance(points[i], first, last)
            if (distance > maxDistance) {
                maxDistance = distance
                maxIndex = i
            }
        }
        
        // If max distance is greater than tolerance, recursively simplify
        return if (maxDistance > tolerance) {
            // Recursively simplify left and right segments
            val leftPoints = douglasPeucker(points.subList(0, maxIndex + 1), tolerance)
            val rightPoints = douglasPeucker(points.subList(maxIndex, points.size), tolerance)
            
            // Combine results (remove duplicate middle point)
            leftPoints.dropLast(1) + rightPoints
        } else {
            // All points are within tolerance, return only endpoints
            listOf(first, last)
        }
    }
    
    /**
     * Calculate perpendicular distance from point to line
     */
    private fun perpendicularDistance(point: LatLng, lineStart: LatLng, lineEnd: LatLng): Double {
        val x = point.latitude
        val y = point.longitude
        val x1 = lineStart.latitude
        val y1 = lineStart.longitude
        val x2 = lineEnd.latitude
        val y2 = lineEnd.longitude
        
        val A = x - x1
        val B = y - y1
        val C = x2 - x1
        val D = y2 - y1
        
        val dot = A * C + B * D
        val lenSq = C * C + D * D
        
        val param = if (lenSq != 0.0) dot / lenSq else -1.0
        
        val xx: Double
        val yy: Double
        
        when {
            param < 0 -> {
                xx = x1
                yy = y1
            }
            param > 1 -> {
                xx = x2
                yy = y2
            }
            else -> {
                xx = x1 + param * C
                yy = y1 + param * D
            }
        }
        
        val dx = x - xx
        val dy = y - yy
        
        return sqrt(dx * dx + dy * dy)
    }
    
    /**
     * Downsample points uniformly to reach target count
     */
    private fun downsampleUniformly(points: List<LatLng>, targetCount: Int): List<LatLng> {
        if (points.size <= targetCount) return points
        
        val result = mutableListOf<LatLng>()
        result.add(points.first()) // Always keep first
        
        val step = (points.size - 1).toDouble() / (targetCount - 1)
        
        for (i in 1 until targetCount - 1) {
            val index = (i * step).roundToInt()
            result.add(points[index])
        }
        
        result.add(points.last()) // Always keep last
        
        return result
    }
    
    /**
     * Calculate total path length in degrees (approximate)
     */
    fun calculatePathLength(points: List<LatLng>): Double {
        if (points.size < 2) return 0.0
        
        var totalLength = 0.0
        for (i in 1 until points.size) {
            val dx = points[i].latitude - points[i - 1].latitude
            val dy = points[i].longitude - points[i - 1].longitude
            totalLength += sqrt(dx * dx + dy * dy)
        }
        
        return totalLength
    }
}




