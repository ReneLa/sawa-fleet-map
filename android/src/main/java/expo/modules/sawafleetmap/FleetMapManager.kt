package expo.modules.sawafleetmap

import android.content.Context
import android.util.Log
import android.view.View
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.Marker
// Using local MapStyleOptions for custom map styling.
import expo.modules.kotlin.Promise
import expo.modules.sawafleetmap.models.Vehicle
import expo.modules.sawafleetmap.models.toVehicle
import kotlinx.coroutines.*
import java.io.IOException

/**
 * Core manager for fleet map functionality
 * Handles Google Maps integration, vehicle markers, and performance monitoring
 */
class FleetMapManager(
    private val context: Context,
    private val apiKey: String
) {
    companion object {
        private const val TAG = "FleetMapManager"
    }
    
    private var googleMap: GoogleMap? = null
    private var nativeClusterManager: NativeClusterManager? = null
    private var module: SawaFleetMapModule? = null // Make this nullable and set it later
    private var view: SawaFleetMapView? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var performanceMonitor: PerformanceMonitor? = null
    
    // Current vehicle data
    private var currentVehicles = listOf<Vehicle>()
    
    // Track the active/centered marker
    private var activeMarkerId: String? = null
    
    fun setViewReference(viewRef: SawaFleetMapView) {
        this.view = viewRef
        Log.d(TAG, "✅ View reference set for event sending")
    }

    // Add method to set module reference after creation
    fun setModuleReference(moduleRef: SawaFleetMapModule) {
        this.module = moduleRef
        Log.d(TAG, "✅ Module reference set for event sending")
    }

    fun setGoogleMap(map: GoogleMap, @Suppress("UNUSED_PARAMETER") mapView: View) {
        this.googleMap = map
        
        // Initialize native clustering
        nativeClusterManager = NativeClusterManager(context, map)
        
        setupMapListeners()
        performanceMonitor = PerformanceMonitor()
        
        Log.d(TAG, "Google Map initialized with native clustering")
    }
    
    private fun setupMapListeners() {
        googleMap?.setOnMarkerClickListener { marker ->
            Log.d(TAG, "🎯 Marker clicked: ${marker.title}, tag: ${marker.tag}")
            
            // Check if this is a vehicle marker
            val vehicle = marker.tag as? Vehicle
            if (vehicle != null) {
                // Check if this marker is already active
                if (activeMarkerId == vehicle.id) {
                    // Same marker tapped again - clear active state
                    activeMarkerId = null
                    Log.d(TAG, "Same vehicle marker tapped again, clearing active state: ${vehicle.numberPlate}")
                    
                    // Send deselect event
                    val vehicleData = createVehicleEventData(vehicle, "deselect")
                    sendVehiclePressEvent(vehicleData)
                    
                    return@setOnMarkerClickListener true
                } else {
                    // New marker tapped - set as active
                    activeMarkerId = vehicle.id
                    
                    // Animate camera to center the marker
                    val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newLatLngZoom(
                        marker.position,
                        15f
                    )
                    googleMap?.animateCamera(cameraUpdate, 1000, null)
                    
                    // Isolate the marker
                    nativeClusterManager?.isolateMarker(vehicle.id)
                    
                    Log.d(TAG, "New vehicle marker clicked, camera centered: ${vehicle.numberPlate}")
                    
                    // Send select event
                    val vehicleData = createVehicleEventData(vehicle, "select")
                    sendVehiclePressEvent(vehicleData)
                    
                    return@setOnMarkerClickListener true
                }
            }
            
            // Delegate to native cluster manager for handling (only for cluster markers)
            nativeClusterManager?.onMarkerClick(marker) ?: false
        }
        
        // Add map click listener to clear active marker when tapping elsewhere
        googleMap?.setOnMapClickListener {
            // Clear active marker
            val currentActiveId = activeMarkerId
            if (currentActiveId != null) {
                activeMarkerId = null
            }
        }
        
        // Add zoom change listener for dynamic clustering and smooth tilting
        googleMap?.setOnCameraIdleListener {
            // Re-cluster when zoom level changes, preserving active marker if exists
            if (currentVehicles.isNotEmpty()) {
                nativeClusterManager?.updateVehicles(currentVehicles, activeMarkerId)
            }
            
            // Notify movement manager of zoom change
            val currentZoom = googleMap?.cameraPosition?.zoom ?: 11f
            nativeClusterManager?.onZoomChanged(currentZoom)
            
            // Log zoom change for debugging
            val formattedZoom = String.format("%.2f", currentZoom)
            Log.d(TAG, "🔍 Zoom changed to: $formattedZoom")
            
            // Apply smooth tilt based on zoom level
            applySmoothTilt()

            // Update focus to nearest individual marker when in detailed view
            // IMPORTANT: Do NOT show focus/bottom callouts when a marker is actively selected
            if (activeMarkerId == null) {
                googleMap?.cameraPosition?.let { cam ->
                    nativeClusterManager?.updateFocusToNearest(cam.target)
                }
            } else {
                // When there is an active marker, ensure any focus callout is hidden
                nativeClusterManager?.dismissAllCallouts()
            }
        }
    }

    /**
     * Create vehicle event data in the format expected by React Native
     */
    private fun createVehicleEventData(vehicle: Vehicle, action: String): Map<String, Any> {
        return mapOf(
            "id" to vehicle.id,
            "action" to action,
            "vehicle" to mapOf(
                "id" to vehicle.id,
                "numberPlate" to vehicle.numberPlate,
                "name" to vehicle.name,
                "status" to vehicle.status.name,
                "latitude" to vehicle.latitude,
                "longitude" to vehicle.longitude,
                "heading" to vehicle.heading,
                "speed" to 0, // Add default speed if not available
                "driverName" to "", // Add default driver name if not available
                "lastUpdate" to System.currentTimeMillis()
            )
        )
    }

    /**
     * Send vehicle press event through the view
     */
    private fun sendVehiclePressEvent(vehicleData: Map<String, Any>) {
        try {
            view?.emitVehiclePressEvent(vehicleData)
            Log.d(TAG, "✅ Vehicle press event sent through view: ${vehicleData["action"]}")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to send vehicle press event: ${e.message}")
        }
    }
    
    /**
     * Update vehicles on the map with native clustering
     * This is the main method called from JavaScript
     */
    fun updateVehicles(vehicleData: List<Map<String, Any>>, promise: Promise) {
        scope.launch {
            try {
                Log.d(TAG, "Received ${vehicleData.size} vehicles from JavaScript")
                
                // Debug log first few vehicles
                vehicleData.take(3).forEachIndexed { index, data ->
                    Log.d(TAG, "Vehicle $index: ${data["numberPlate"]} at ${data["latitude"]}, ${data["longitude"]}")
                }
                
                val vehicles = vehicleData.map { it.toVehicle() }
                
                // Use native clustering for smooth updates, preserving active marker if exists
                // Check if data has changed by comparing with previous vehicles
                val dataChanged = hasDataChanged(vehicles)
                nativeClusterManager?.updateVehicles(vehicles, activeMarkerId, dataChanged)
                
                currentVehicles = vehicles
                promise.resolve(mapOf("success" to true, "count" to vehicles.size))
                Log.d(TAG, "✅ Successfully updated ${vehicles.size} vehicles on map")
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error updating vehicles: ${e.message}", e)
                promise.reject("UPDATE_ERROR", e.message ?: "Unknown error", e)
            }
        }
    }
    
    /**
     * Focus on a specific vehicle with smooth native clustering animation
     */
    fun focusVehicle(vehicleId: String, promise: Promise) {
        val vehicle = currentVehicles.find { it.id == vehicleId }
        if (vehicle != null) {
            // Use advanced cluster manager for smooth focus animation
            nativeClusterManager?.focusVehicle(vehicleId)
            promise.resolve(true)
            Log.d(TAG, "Focused on vehicle: ${vehicle.numberPlate}")
        } else {
            promise.reject("VEHICLE_NOT_FOUND", "Vehicle with id $vehicleId not found", null)
        }
    }
    
    /**
     * Break a cluster to show individual vehicles
     */
    fun breakCluster(clusterId: String, promise: Promise) {
        nativeClusterManager?.breakCluster(clusterId)
        promise.resolve(mapOf("success" to true, "clusterId" to clusterId))
        Log.d(TAG, "Breaking cluster: $clusterId")
    }
    
    /**
     * Get performance metrics including clustering and zoom tier data
     */
    fun getPerformanceMetrics(promise: Promise) {
        val baseMetrics = performanceMonitor?.getMetrics() ?: mapOf()
        val clusterMetrics = nativeClusterManager?.getPerformanceMetrics() ?: mapOf()
        
        val metrics = baseMetrics + clusterMetrics + mapOf(
            "vehicleCount" to currentVehicles.size,
            "timestamp" to System.currentTimeMillis()
        )
        promise.resolve(metrics)
    }
    
    /**
     * Get zoom tier configuration
     */
    fun getZoomTierConfiguration(promise: Promise) {
        val config = nativeClusterManager?.getZoomTierConfiguration() ?: mapOf()
        promise.resolve(config)
    }

    /**
     * Get current user location
     */
    fun getCurrentLocation(): Map<String, Any>? {
        // For now, return default location (Kigali, Rwanda)
        // In a real implementation, you would get the actual user location
        return try {
            mapOf(
                "latitude" to -1.9441,
                "longitude" to 30.0619,
                "accuracy" to 15.0
            )
        } catch (e: IOException) {
            Log.e(TAG, "❌ Failed to get current location: ${e.message}")
            null
        }
    }

    /**
     * Center map on user location (defaults to Kigali, Rwanda)
     */
    fun centerOnUserLocation() {
        googleMap?.let { map ->
            // Default to Kigali, Rwanda coordinates if location not available
            val defaultLatLng = com.google.android.gms.maps.model.LatLng(-1.9441, 30.0619)
            
            // Animate camera to user location with zoom level that shows markers
            map.animateCamera(
                com.google.android.gms.maps.CameraUpdateFactory.newLatLngZoom(defaultLatLng, 11f),
                2000,
                object : com.google.android.gms.maps.GoogleMap.CancelableCallback {
                    override fun onFinish() {
                        Log.d(TAG, "✅ Map animation to Kigali completed - markers should be visible now!")
                    }
                    override fun onCancel() {
                        Log.d(TAG, "⚠️ Map animation was cancelled")
                    }
                }
            )
            
            Log.d(TAG, "🗺️ Map centering on Kigali: ${defaultLatLng.latitude}, ${defaultLatLng.longitude} at zoom 11")
        }
    }

    /**
     * Zoom in on the map
     */
    fun zoomIn() {
        googleMap?.let { map ->
            val currentZoom = map.cameraPosition.zoom
            val newZoom = minOf(currentZoom + 1, 20f)
            map.animateCamera(
                com.google.android.gms.maps.CameraUpdateFactory.zoomIn(),
                300,
                null
            )
            Log.d(TAG, "🔍 Zoom in: ${String.format("%.1f", currentZoom)} → ${String.format("%.1f", newZoom)}")
        }
    }

    /**
     * Zoom out on the map
     */
    fun zoomOut() {
        googleMap?.let { map ->
            val currentZoom = map.cameraPosition.zoom
            val newZoom = maxOf(currentZoom - 1, 5f)
            map.animateCamera(
                com.google.android.gms.maps.CameraUpdateFactory.zoomOut(),
                300,
                null
            )
            Log.d(TAG, "🔍 Zoom out: ${String.format("%.1f", currentZoom)} → ${String.format("%.1f", newZoom)}")
        }
    }

    /**
     * Switch map type (normal, hybrid)
     */
    fun switchMapType() {
        googleMap?.let { map ->
            val currentType = map.mapType
            val newType = when (currentType) {
                GoogleMap.MAP_TYPE_NORMAL -> GoogleMap.MAP_TYPE_HYBRID
                else -> GoogleMap.MAP_TYPE_NORMAL
            }
            map.mapType = newType
            Log.d(TAG, "🗺️ Map type switched to: $newType")
        }
    }

    /**
     * Apply smooth tilt based on zoom level for intuitive experience
     */
    private fun applySmoothTilt() {
        googleMap?.let { map ->
            val currentZoom = map.cameraPosition.zoom
            val currentTilt = map.cameraPosition.tilt
            
            // Calculate target tilt based on zoom tier
            val targetTilt = when {
                currentZoom <= 8f -> 0f // FAR_VIEW: Flat view
                currentZoom <= 11f -> 15f // MEDIUM_VIEW: Slight tilt
                currentZoom <= 14f -> 30f // CLOSE_VIEW: Medium tilt
                else -> 45f // DETAILED_VIEW: Steep tilt
            }
            
            // Only animate if tilt change is significant (>2 degrees)
            if (kotlin.math.abs(currentTilt - targetTilt) > 2f) {
                val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newCameraPosition(
                    com.google.android.gms.maps.model.CameraPosition.Builder()
                        .target(map.cameraPosition.target)
                        .zoom(currentZoom)
                        .bearing(map.cameraPosition.bearing)
                        .tilt(targetTilt)
                        .build()
                )
                
                map.animateCamera(cameraUpdate, 800, null)
                
                Log.d(TAG, "🎯 Smooth tilt: ${currentTilt}° → ${targetTilt}° (zoom: ${String.format("%.1f", currentZoom)})")
            }
        }
    }

    /**
     * Clean up resources
     */
    /**
     * Set marker visibility - show only selected vehicle
     */
    fun setMarkerVisibility(selectedVehicleId: String, showOnlySelected: Boolean) {
        if (showOnlySelected) {
            // Hide all markers except the selected one
            nativeClusterManager?.setMarkerVisibility(selectedVehicleId, true)
            Log.d(TAG, "Showing only selected vehicle: $selectedVehicleId")
        } else {
            // Show all markers
            showAllMarkers()
        }
    }

    /**
     * Show all markers
     */
    fun showAllMarkers() {
        nativeClusterManager?.showAllMarkers()
        Log.d(TAG, "Showing all markers")
    }

    /**
     * Get current selected vehicle ID for persistence
     */
    fun getSelectedVehicleId(): String? {
        return nativeClusterManager?.getSelectedVehicleId()
    }

    /**
     * Check if vehicle data has changed (for triggering animations)
     */
    private fun hasDataChanged(newVehicles: List<Vehicle>): Boolean {
        if (currentVehicles.isEmpty()) return false
        
        for (newVehicle in newVehicles) {
            val oldVehicle = currentVehicles.find { it.id == newVehicle.id }
            if (oldVehicle == null) {
                Log.d(TAG, "New vehicle detected: ${newVehicle.id}")
                return true
            }
            
            // Check if latestPositions has changed
            if (oldVehicle.latestPositions != newVehicle.latestPositions) {
                Log.d(TAG, "latestPositions changed for vehicle: ${newVehicle.id}")
                return true
            }
            
            // Check if position has changed significantly
            val distance = FloatArray(1)
            android.location.Location.distanceBetween(
                oldVehicle.latitude, oldVehicle.longitude,
                newVehicle.latitude, newVehicle.longitude,
                distance
            )
            if (distance[0] > 10) { // 10 meters threshold
                Log.d(TAG, "Position changed significantly for vehicle: ${newVehicle.id}")
                return true
            }
        }
        
        return false
    }

    /**
     * Get vehicle data by ID for UI-driven selection
     */
    fun getCurrentVehicleData(vehicleId: String): Map<String, Any>? {
        val vehicle = currentVehicles.find { it.id == vehicleId }
        return vehicle?.let { v ->
            mapOf(
                "id" to v.id,
                "numberPlate" to v.numberPlate,
                "name" to v.name,
                "status" to v.status.name,
                "latitude" to v.latitude,
                "longitude" to v.longitude,
                "heading" to v.heading,
                "speed" to 0, // Add default speed if not available
                "driverName" to "", // Add default driver name if not available
                "lastUpdate" to System.currentTimeMillis()
            )
        }
    }
    
    /**
     * Isolate a single marker by hiding all others
     */
    fun isolateMarker(vehicleId: String) {
        nativeClusterManager?.isolateMarker(vehicleId)
        Log.d(TAG, "🎯 Isolated marker for vehicle: $vehicleId")
    }
    
    /**
     * Restore all markers after isolation
     */
    fun restoreMarkers() {
        nativeClusterManager?.restoreMarkers()
        Log.d(TAG, "🔄 Restored all markers")
    }

    fun cleanup() {
        scope.cancel()
        nativeClusterManager?.cleanup()
        performanceMonitor = null
        Log.d(TAG, "FleetMapManager cleaned up")
    }
}

/**
 * Simple performance monitoring class
 */
private class PerformanceMonitor {
    fun getMetrics(): Map<String, Any> {
        val runtime = Runtime.getRuntime()
        return mapOf(
            "memoryUsed" to (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024,
            "memoryTotal" to runtime.totalMemory() / 1024 / 1024,
            "timestamp" to System.currentTimeMillis()
        )
    }
}