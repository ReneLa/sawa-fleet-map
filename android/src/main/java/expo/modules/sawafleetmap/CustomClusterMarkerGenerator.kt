package expo.modules.sawafleetmap

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory

/**
 * Custom cluster marker generator with app's primary color and car icon
 */
class CustomClusterMarkerGenerator(private val context: Context) {
    
    companion object {
        private const val TAG = "CustomClusterMarker"
        private const val CLUSTER_SIZE_BASE = 140 // Base cluster container size (MEDIUM_VIEW)
        private const val CAR_ICON_SIZE = 160 // Fixed car size (doesn't scale with zoom)
        private const val COUNT_BADGE_SIZE = 40 // Increased from 32 to 40 for better proportion
        private const val APP_PRIMARY_COLOR = "#3B82F6" // hsl(217, 89%, 61%) converted to hex
        private const val CALLOUT_MIN_WIDTH_DP = 36
        private const val CALLOUT_MIN_HEIGHT_DP = 24
        private const val CALLOUT_PADDING_H_DP = 10
        private const val CALLOUT_PADDING_V_DP = 6
    }
    
    private var carIconBitmap: Bitmap? = null
    
    init {
        initializeCarIcon()
    }
    
    /**
     * Load car icon from drawable resources
     */
    private fun initializeCarIcon() {
        try {
            val resourceId = context.resources.getIdentifier("car_marker", "drawable", context.packageName)
            if (resourceId != 0) {
                val drawable = ContextCompat.getDrawable(context, resourceId)
                drawable?.let { d ->
                    // Use fixed size for the base car icon (120px)
                    val bitmap = Bitmap.createBitmap(CAR_ICON_SIZE, CAR_ICON_SIZE, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    d.setBounds(0, 0, CAR_ICON_SIZE, CAR_ICON_SIZE)
                    d.draw(canvas)
                    carIconBitmap = bitmap
                    Log.d(TAG, "✅ Car icon loaded successfully (${CAR_ICON_SIZE}x${CAR_ICON_SIZE}px) - fixed size")
                }
            } else {
                Log.w(TAG, "⚠️ car_marker drawable not found, will use fallback")
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error loading car icon: ${e.message}")
        }
    }
    
    /**
     * Create cluster marker: car image centered with count badge at top-right
     * Design: callout background circle with car centered, no border, count badge with number
     */
    fun createClusterMarker(count: Int, label: String? = null, zoomLevel: Float = 0f): BitmapDescriptor {
        val scale = context.resources.displayMetrics.density
        
        // Fixed car size (doesn't scale with zoom)
        val carSize = CAR_ICON_SIZE
        
        // Determine cluster container size based on zoom level
        val clusterSize = when {
            zoomLevel <= 8f -> 130 // FAR_VIEW: 130px container
            zoomLevel <= 11f -> 140 // MEDIUM_VIEW: 140px container
            else -> 150 // CLOSE_VIEW: 150px container
        }
        
        // Create bitmap with cluster size
        val bitmap = Bitmap.createBitmap(clusterSize, clusterSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Draw callout background color circle (#313131)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#313131") // Same as callout background
            style = Paint.Style.FILL
        }
        val centerX = clusterSize / 2f
        val centerY = clusterSize / 2f
        val radius = clusterSize / 2f
        canvas.drawCircle(centerX, centerY, radius, bgPaint)
        
        // Draw car icon centered in the cluster (fixed size)
        carIconBitmap?.let { carIcon ->
            val scaled = if (carIcon.width != carSize || carIcon.height != carSize) {
                Bitmap.createScaledBitmap(carIcon, carSize, carSize, true)
            } else carIcon
            val carX = centerX - scaled.width / 2f
            val carY = centerY - scaled.height / 2f
            canvas.drawBitmap(scaled, carX, carY, null)
        } ?: run {
            drawFallbackCarIcon(canvas, centerX, centerY)
        }
        
        // Draw count badge at top-right corner (scaled proportionally)
        drawCountBadge(canvas, count, centerX, centerY, radius)

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }
    
    /**
     * Draw count badge at top-right corner of cluster (scaled proportionally)
     */
    private fun drawCountBadge(
        canvas: Canvas,
        count: Int,
        clusterCenterX: Float,
        clusterCenterY: Float,
        clusterRadius: Float
    ) {
        // Scale badge proportionally to cluster size
        val badgeRadius = (clusterRadius * 0.4f).coerceAtLeast(COUNT_BADGE_SIZE / 2f)
        
        // Position badge at top-right corner of cluster circle
        val badgeCenterX = clusterCenterX + clusterRadius * 0.6f
        val badgeCenterY = clusterCenterY - clusterRadius * 0.6f
        
        // Badge background (yellow like reference image)
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD700") // Yellow background
            style = Paint.Style.FILL
        }
        canvas.drawCircle(badgeCenterX, badgeCenterY, badgeRadius, badgePaint)

        // Badge border (black)
        val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawCircle(badgeCenterX, badgeCenterY, badgeRadius, badgeBorderPaint)
        
        // Draw count number with increased text size
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (badgeRadius * 0.8f).coerceAtLeast(16f) // Increased from 0.6f to 0.8f and min from 12f to 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        
        // Draw count number perfectly centered in badge
        val countText = count.toString()
        // Calculate proper Y position to center text vertically in the badge
        val textHeight = textPaint.descent() - textPaint.ascent()
        val countY = badgeCenterY - textHeight / 2f - textPaint.ascent()
        canvas.drawText(countText, badgeCenterX, countY, textPaint)
    }
    
    /**
     * Draw fallback car icon if car_marker drawable is not available
     */
    private fun drawFallbackCarIcon(canvas: Canvas, centerX: Float, centerY: Float) {
        val carPaint = Paint().apply {
            color = Color.WHITE
            isAntiAlias = true
            style = Paint.Style.FILL
        }
        
        // Simple car body (rectangle with rounded corners)
        val carWidth = 40f
        val carHeight = 20f
        val carRect = RectF(
            centerX - carWidth / 2f,
            centerY - carHeight / 2f,
            centerX + carWidth / 2f,
            centerY + carHeight / 2f
        )
        
        // Draw car body with rounded corners
        canvas.drawRoundRect(carRect, 4f, 4f, carPaint)
        
        // Draw wheels
        val wheelRadius = 6f
        val wheelY = centerY + carHeight / 2f - 2f
        
        // Left wheel
        canvas.drawCircle(centerX - carWidth / 3f, wheelY, wheelRadius, carPaint)
        // Right wheel
        canvas.drawCircle(centerX + carWidth / 3f, wheelY, wheelRadius, carPaint)
    }
}
