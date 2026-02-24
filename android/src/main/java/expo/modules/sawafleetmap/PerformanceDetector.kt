package expo.modules.sawafleetmap

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Performance Tier Detector - Detects device capability for optimal settings
 * 
 * Strategy:
 * - HIGH: Modern flagship devices (4GB+ RAM, 8+ cores, 2016+)
 * - MEDIUM: Mid-range devices (2-4GB RAM, 4-8 cores)
 * - LOW: Budget/older devices (<2GB RAM, <4 cores, or old Android)
 */
object PerformanceDetector {
    private const val TAG = "PerformanceDetector"
    
    enum class PerformanceTier {
        HIGH, MEDIUM, LOW
    }
    
    data class PerformanceConfig(
        val tier: PerformanceTier,
        val maxConcurrentAnimations: Int,
        val targetFrameInterval: Long, // milliseconds between frames
        val clusteringAlwaysEnabled: Boolean,
        val enableTilt: Boolean,
        val polylineMaxPoints: Int,
        val polylineSimplificationTolerance: Double,
        val useCustomMapStyle: Boolean
    )
    
    private var cachedTier: PerformanceTier? = null
    private var cachedConfig: PerformanceConfig? = null
    
    /**
     * Detect device performance tier
     */
    fun detectTier(context: Context): PerformanceTier {
        if (cachedTier != null) return cachedTier!!
        
        val runtime = Runtime.getRuntime()
        val totalRamMB = runtime.maxMemory() / (1024 * 1024)
        val cores = runtime.availableProcessors()
        val apiLevel = Build.VERSION.SDK_INT
        
        // Get total device RAM (more accurate than app heap)
        val totalDeviceRamMB = getTotalDeviceRam()
        
        val tier = when {
            // HIGH TIER: Modern devices
            totalDeviceRamMB >= 4096 && cores >= 8 && apiLevel >= 26 -> PerformanceTier.HIGH
            
            // Also HIGH: Powerful devices even if older
            totalDeviceRamMB >= 6144 && cores >= 8 -> PerformanceTier.HIGH
            
            // MEDIUM TIER: Mid-range devices
            totalDeviceRamMB >= 2048 && cores >= 4 && apiLevel >= 23 -> PerformanceTier.MEDIUM
            
            // LOW TIER: Budget/older devices
            else -> PerformanceTier.LOW
        }
        
        cachedTier = tier
        
        Log.i(TAG, """
            ┌─────────────────────────────────────────┐
            │ Performance Detection Results           │
            ├─────────────────────────────────────────┤
            │ Device RAM: ${totalDeviceRamMB}MB (app heap: ${totalRamMB}MB)
            │ CPU Cores: $cores
            │ Android API: $apiLevel (${Build.VERSION.RELEASE})
            │ Tier: $tier
            └─────────────────────────────────────────┘
        """.trimIndent())
        
        return tier
    }
    
    /**
     * Get optimized configuration for detected tier
     */
    fun getConfig(context: Context): PerformanceConfig {
        if (cachedConfig != null) return cachedConfig!!
        
        val tier = detectTier(context)
        
        val config = when (tier) {
            PerformanceTier.LOW -> PerformanceConfig(
                tier = tier,
                maxConcurrentAnimations = 1, // Only 1 animation at a time
                targetFrameInterval = 33L, // ~30fps
                clusteringAlwaysEnabled = true, // Force clustering
                enableTilt = false, // Disable 3D
                polylineMaxPoints = 20, // Heavily simplified polylines
                polylineSimplificationTolerance = 0.0001, // Aggressive simplification
                useCustomMapStyle = false // Use Google default
            )
            
            PerformanceTier.MEDIUM -> PerformanceConfig(
                tier = tier,
                maxConcurrentAnimations = 3, // Limited animations
                targetFrameInterval = 22L, // ~45fps
                clusteringAlwaysEnabled = false, // Smart clustering
                enableTilt = true, // Enable tilt
                polylineMaxPoints = 40, // Moderate simplification
                polylineSimplificationTolerance = 0.00005, // Moderate simplification
                useCustomMapStyle = false // Use Google default
            )
            
            PerformanceTier.HIGH -> PerformanceConfig(
                tier = tier,
                maxConcurrentAnimations = 6, // More animations (reduced from 8)
                targetFrameInterval = 16L, // ~60fps
                clusteringAlwaysEnabled = false, // Smart clustering
                enableTilt = true, // Full 3D support
                polylineMaxPoints = 100, // Full detail
                polylineSimplificationTolerance = 0.00001, // Minimal simplification
                useCustomMapStyle = true // Custom style
            )
        }
        
        cachedConfig = config
        
        Log.i(TAG, """
            Configuration for $tier:
            - Max animations: ${config.maxConcurrentAnimations}
            - Target FPS: ${1000 / config.targetFrameInterval}
            - Tilt enabled: ${config.enableTilt}
            - Polyline max points: ${config.polylineMaxPoints}
            - Custom map style: ${config.useCustomMapStyle}
        """.trimIndent())
        
        return config
    }
    
    /**
     * Get total device RAM in MB
     */
    private fun getTotalDeviceRam(): Long {
        return try {
            val memInfo = File("/proc/meminfo").readLines()
                .first { it.startsWith("MemTotal:") }
            val totalKB = memInfo.split("\\s+".toRegex())[1].toLong()
            totalKB / 1024 // Convert to MB
        } catch (e: Exception) {
            Log.w(TAG, "Could not read /proc/meminfo, falling back to Runtime", e)
            Runtime.getRuntime().maxMemory() / (1024 * 1024)
        }
    }
    
    /**
     * Clear cache (for testing)
     */
    fun clearCache() {
        cachedTier = null
        cachedConfig = null
    }
}




