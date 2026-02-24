package expo.modules.sawafleetmap.models

import com.google.android.gms.maps.model.LatLng

/**
 * Vehicle data model representing a fleet vehicle on the map
 */
data class Vehicle(
    val id: String,
    val name: String,
    val numberPlate: String,
    val latitude: Double,
    val longitude: Double,
    val heading: Float = 0f,
    val speed: Float = 0f,
    val status: VehicleStatus = VehicleStatus.ACTIVE,
    val driverName: String? = null,
    val lastUpdate: Long = System.currentTimeMillis(),
    val latestPositions: String? = null,
    val trail: List<LatLng>? = null, // Trail property as array of coordinates
    val icon: String? = null // URL for custom vehicle marker icon
) {
    fun toLatLng(): LatLng = LatLng(latitude, longitude)
    
    // Parse latestPositions string to coordinate array
    fun getMovementPath(): List<Pair<Double, Double>> {
        if (latestPositions.isNullOrEmpty()) return emptyList()
        
        return try {
            latestPositions.split(";")
                .mapNotNull { coord ->
                    val parts = coord.split("/")
                    if (parts.size == 2) {
                        val lat = parts[0].toDoubleOrNull()
                        val lng = parts[1].toDoubleOrNull()
                        if (lat != null && lng != null) {
                            lat to lng
                        } else null
                    } else null
                }
                .take(8) // Maximum 8 points for performance
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    // Get current position as coordinate pair
    fun getCurrentPosition(): Pair<Double, Double> = latitude to longitude
    
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "numberPlate" to numberPlate,
        "latitude" to latitude,
        "longitude" to longitude,
        "heading" to heading,
        "speed" to speed,
        "status" to status.name.lowercase(),
        "driverName" to driverName,
        "lastUpdate" to lastUpdate,
        "latestPositions" to latestPositions
    )
}

enum class VehicleStatus {
    ACTIVE,
    IDLE, 
    STOPPED,
    OFFLINE
}

/**
 * Extension function to convert Map from JavaScript to Vehicle
 */
fun Map<String, Any>.toVehicle(): Vehicle {
    // Parse trail coordinates from the new trail format
    val trailCoordinates = (this["trail"] as? List<*>)?.mapNotNull { coord ->
        (coord as? Map<*, *>)?.let { coordMap ->
            val lat = (coordMap["latitude"] as? Number)?.toDouble()
            val lng = (coordMap["longitude"] as? Number)?.toDouble()
            if (lat != null && lng != null) {
                LatLng(lat, lng)
            } else null
        }
    }
    
    return Vehicle(
        id = this["id"]?.toString() ?: "",
        name = this["name"]?.toString() ?: "",
        numberPlate = this["numberPlate"]?.toString() ?: "",
        latitude = (this["latitude"] as? Number)?.toDouble() ?: 0.0,
        longitude = (this["longitude"] as? Number)?.toDouble() ?: 0.0,
        heading = (this["heading"] as? Number)?.toFloat() ?: 0f,
        speed = (this["speed"] as? Number)?.toFloat() ?: 0f,
        status = when (this["status"]?.toString()?.uppercase()) {
            "ACTIVE" -> VehicleStatus.ACTIVE
            "IDLE" -> VehicleStatus.IDLE
            "STOPPED" -> VehicleStatus.STOPPED
            "OFFLINE" -> VehicleStatus.OFFLINE
            else -> VehicleStatus.ACTIVE
        },
        driverName = this["driverName"]?.toString(),
        lastUpdate = (this["lastUpdate"] as? Number)?.toLong() ?: System.currentTimeMillis(),
        latestPositions = this["latestPositions"]?.toString(),
        trail = trailCoordinates,
        icon = this["icon"]?.toString() // Custom icon URL
    )
}
