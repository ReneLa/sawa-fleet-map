package expo.modules.sawafleetmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.util.Log
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.security.MessageDigest

/**
 * High-performance icon cache for vehicle markers
 * Handles URL-based icons with disk + memory caching and fallback to local assets
 */
class VehicleIconCache(private val context: Context) {
    companion object {
        private const val TAG = "VehicleIconCache"
        private const val CACHE_DIR = "VehicleIcons"
        private const val MAX_MEMORY_CACHE_SIZE = 50 * 1024 * 1024 // 50MB
        private const val CACHE_MAX_AGE_DAYS = 7
    }

    // Memory cache for quick access
    private val memoryCache: LruCache<String, BitmapDescriptor> = object : LruCache<String, BitmapDescriptor>(MAX_MEMORY_CACHE_SIZE) {
        override fun sizeOf(key: String, value: BitmapDescriptor): Int {
            // Estimate size (rough approximation)
            return 1024 * 1024 // 1MB per icon estimate
        }
    }

    // Disk cache directory
    private val diskCacheDir: File = File(context.cacheDir, CACHE_DIR).apply {
        if (!exists()) {
            mkdirs()
        }
    }

    // Track ongoing downloads to avoid duplicates
    private val activeDownloads = mutableSetOf<String>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        // Clear old cache on init
        clearOldCache()
    }

    /**
     * Load icon from URL with caching, or fallback to local asset
     * @param iconURL URL string for the vehicle icon
     * @param status Vehicle status for fallback ("ACTIVE", "OFFLINE", "IDLE")
     * @param widthDp Target width in dp
     * @param heightDp Target height in dp
     * @param callback Callback with the loaded BitmapDescriptor
     */
    fun loadIcon(
        iconURL: String?,
        status: String,
        widthDp: Int,
        heightDp: Int,
        callback: (BitmapDescriptor?) -> Unit
    ) {
        // If no URL provided, use local asset immediately
        if (iconURL.isNullOrEmpty()) {
            callback(loadLocalAsset(status, widthDp, heightDp))
            return
        }

        val cacheKey = "${iconURL}_${widthDp}x${heightDp}"

        // Check memory cache first (instant)
        memoryCache.get(cacheKey)?.let {
            callback(it)
            return
        }

        // Check disk cache second (fast)
        loadFromDiskCache(iconURL, widthDp, heightDp)?.let { descriptor ->
            memoryCache.put(cacheKey, descriptor)
            callback(descriptor)
            return
        }

        // Download from network (slow) - use coroutine for async
        scope.launch {
            val result = downloadIcon(iconURL, cacheKey, widthDp, heightDp, status)
            withContext(Dispatchers.Main) {
                callback(result)
            }
        }
    }

    /**
     * Download icon from network
     */
    private suspend fun downloadIcon(
        iconURL: String,
        cacheKey: String,
        widthDp: Int,
        heightDp: Int,
        status: String
    ): BitmapDescriptor? = withContext(Dispatchers.IO) {
        // Check if already downloading
        synchronized(activeDownloads) {
            if (activeDownloads.contains(iconURL)) {
                // Return local asset while downloading
                return@withContext loadLocalAsset(status, widthDp, heightDp)
            }
            activeDownloads.add(iconURL)
        }

        try {
            val url = URL(iconURL)
            val connection = url.openConnection()
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            val inputStream = connection.getInputStream()
            val bitmap = BitmapFactory.decodeStream(inputStream)
            inputStream.close()

            if (bitmap == null) {
                Log.e(TAG, "❌ Invalid image data from $iconURL")
                return@withContext loadLocalAsset(status, widthDp, heightDp)
            }

            // Scale the bitmap to exact dimensions
            val scaledBitmap = scaleBitmapToSize(bitmap, widthDp, heightDp)
            val descriptor = BitmapDescriptorFactory.fromBitmap(scaledBitmap)

            // Save to disk cache
            saveToDiskCache(scaledBitmap, iconURL, widthDp, heightDp)

            // Save to memory cache
            memoryCache.put(cacheKey, descriptor)

            Log.d(TAG, "✅ Downloaded and cached icon from $iconURL")

            descriptor
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to download icon from $iconURL: ${e.message}")
            loadLocalAsset(status, widthDp, heightDp)
        } finally {
            synchronized(activeDownloads) {
                activeDownloads.remove(iconURL)
            }
        }
    }

    /**
     * Load local asset as fallback
     */
    private fun loadLocalAsset(status: String, widthDp: Int, heightDp: Int): BitmapDescriptor? {
        val iconName = when (status.uppercase()) {
            "ACTIVE", "MOVING" -> "car_active"
            "OFFLINE" -> "car_offline"
            "IDLE", "STOPPED" -> "car_stop"
            else -> "car_active"
        }

        val resId = context.resources.getIdentifier(iconName, "drawable", context.packageName)
        if (resId == 0) {
            Log.w(TAG, "⚠️ Could not find local asset: $iconName")
            return null
        }

        return createCarMarkerIcon(resId, widthDp, heightDp)
    }

    /**
     * Create a properly scaled car marker icon with aspect ratio preservation
     */
    private fun createCarMarkerIcon(resId: Int, widthDp: Int, heightDp: Int): BitmapDescriptor? {
        return try {
            val density = context.resources.displayMetrics.density
            val widthPx = (widthDp * density).toInt()
            val heightPx = (heightDp * density).toInt()

            val drawable = ContextCompat.getDrawable(context, resId) ?: return null
            val originalWidth = drawable.intrinsicWidth
            val originalHeight = drawable.intrinsicHeight

            if (originalWidth <= 0 || originalHeight <= 0) return null

            val aspectRatio = originalWidth.toFloat() / originalHeight.toFloat()
            val targetAspectRatio = widthPx.toFloat() / heightPx.toFloat()

            val targetWidth: Int
            val targetHeight: Int

            if (aspectRatio > targetAspectRatio) {
                // Image is wider - fit to width
                targetWidth = widthPx
                targetHeight = (widthPx / aspectRatio).toInt()
            } else {
                // Image is taller - fit to height
                targetWidth = (heightPx * aspectRatio).toInt()
                targetHeight = heightPx
            }

            val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, targetWidth, targetHeight)
            drawable.draw(canvas)

            BitmapDescriptorFactory.fromBitmap(bitmap)
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error creating car marker icon: ${e.message}")
            null
        }
    }

    /**
     * Scale bitmap to exact dimensions while maintaining aspect ratio
     */
    private fun scaleBitmapToSize(bitmap: Bitmap, widthDp: Int, heightDp: Int): Bitmap {
        val density = context.resources.displayMetrics.density
        val widthPx = (widthDp * density).toInt()
        val heightPx = (heightDp * density).toInt()

        val originalWidth = bitmap.width
        val originalHeight = bitmap.height
        val aspectRatio = originalWidth.toFloat() / originalHeight.toFloat()
        val targetAspectRatio = widthPx.toFloat() / heightPx.toFloat()

        val targetWidth: Int
        val targetHeight: Int

        if (aspectRatio > targetAspectRatio) {
            // Image is wider - fit to width
            targetWidth = widthPx
            targetHeight = (widthPx / aspectRatio).toInt()
        } else {
            // Image is taller - fit to height
            targetWidth = (heightPx * aspectRatio).toInt()
            targetHeight = heightPx
        }

        val matrix = Matrix()
        val scaleX = targetWidth.toFloat() / originalWidth
        val scaleY = targetHeight.toFloat() / originalHeight
        matrix.setScale(scaleX, scaleY)

        return Bitmap.createBitmap(bitmap, 0, 0, originalWidth, originalHeight, matrix, true)
    }

    /**
     * Save bitmap to disk cache
     */
    private fun saveToDiskCache(bitmap: Bitmap, url: String, width: Int, height: Int) {
        try {
            val fileName = cacheFileName(url, width, height)
            val file = File(diskCacheDir, fileName)
            val outputStream = FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            outputStream.flush()
            outputStream.close()
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error saving to disk cache: ${e.message}")
        }
    }

    /**
     * Load bitmap from disk cache
     */
    private fun loadFromDiskCache(url: String, width: Int, height: Int): BitmapDescriptor? {
        return try {
            val fileName = cacheFileName(url, width, height)
            val file = File(diskCacheDir, fileName)

            if (!file.exists()) return null

            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            if (bitmap != null) {
                BitmapDescriptorFactory.fromBitmap(bitmap)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error loading from disk cache: ${e.message}")
            null
        }
    }

    /**
     * Generate cache file name from URL and dimensions
     */
    private fun cacheFileName(url: String, width: Int, height: Int): String {
        val urlHash = url.hashCode().toString()
        return "vehicle_icon_${urlHash}_${width}x${height}.png"
    }

    /**
     * Clear old cache files (older than 7 days)
     */
    private fun clearOldCache() {
        try {
            val files = diskCacheDir.listFiles() ?: return
            val cutoffTime = System.currentTimeMillis() - (CACHE_MAX_AGE_DAYS * 24 * 60 * 60 * 1000)

            files.forEach { file ->
                if (file.lastModified() < cutoffTime) {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error clearing old cache: ${e.message}")
        }
    }

    /**
     * Cleanup resources
     */
    fun cleanup() {
        scope.cancel()
        memoryCache.evictAll()
    }
}
