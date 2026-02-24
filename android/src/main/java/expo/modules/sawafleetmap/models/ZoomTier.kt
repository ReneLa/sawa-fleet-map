package expo.modules.sawafleetmap.models

/**
 * Zoom tier definitions for different map zoom levels
 */
data class ZoomTier(
    val name: String,
    val minZoom: Float,
    val maxZoom: Float,
    val clusterThreshold: Int,
    val markerStyle: VehicleMarkerStyle
)

/**
 * Vehicle marker styles for different zoom levels
 */
sealed class VehicleMarkerStyle {
    object ClusterDot : VehicleMarkerStyle()
    object StatusDot : VehicleMarkerStyle()
    data class VehicleIcon(val showDirection: Boolean = false) : VehicleMarkerStyle()
    data class DetailedMarker(
        val showNumberPlate: Boolean = true,
        val showSpeed: Boolean = true,
        val showDriver: Boolean = true
    ) : VehicleMarkerStyle()
}

/**
 * Zoom tier configuration
 */
data class ZoomTierConfig(
    val tiers: List<ZoomTier>
) {
    companion object {
        fun getDefault(): ZoomTierConfig {
            return ZoomTierConfig(
                listOf(
                    ZoomTier("city", 0f, 8f, 50, VehicleMarkerStyle.ClusterDot),
                    ZoomTier("district", 8f, 12f, 20, VehicleMarkerStyle.StatusDot),
                    ZoomTier("neighborhood", 12f, 16f, 10, VehicleMarkerStyle.VehicleIcon()),
                    ZoomTier("street", 16f, 20f, 5, VehicleMarkerStyle.DetailedMarker())
                )
            )
        }
    }
    
    fun getTierForZoom(zoom: Float): ZoomTier {
        return tiers.find { zoom >= it.minZoom && zoom < it.maxZoom } 
            ?: tiers.last()
    }
}
