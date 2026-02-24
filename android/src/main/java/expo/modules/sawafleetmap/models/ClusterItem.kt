package expo.modules.sawafleetmap.models

import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.clustering.ClusterItem as GoogleClusterItem

/**
 * ClusterItem implementation for Vehicle clustering
 * This integrates with Google Maps Android clustering utilities
 */
data class VehicleClusterItem(
    private val vehicle: Vehicle
) : GoogleClusterItem {
    
    override fun getPosition(): LatLng = vehicle.toLatLng()
    
    override fun getTitle(): String = vehicle.numberPlate
    
    override fun getSnippet(): String = "${vehicle.name} - ${vehicle.status.name}"
    
    fun getZIndex(): Float = when (vehicle.status) {
        VehicleStatus.ACTIVE -> 4f
        VehicleStatus.IDLE -> 3f  
        VehicleStatus.STOPPED -> 2f
        VehicleStatus.OFFLINE -> 1f
    }
    
    fun getVehicle(): Vehicle = vehicle
}

/**
 * Custom cluster for holding multiple vehicles
 */
data class VehicleCluster(
    val vehicles: List<Vehicle>,
    val centerPosition: LatLng,
    val size: Int = vehicles.size
) {
    fun toMap(): Map<String, Any> = mapOf(
        "vehicles" to vehicles.map { it.toMap() },
        "centerPosition" to mapOf(
            "latitude" to centerPosition.latitude,
            "longitude" to centerPosition.longitude
        ),
        "size" to size
    )
}
