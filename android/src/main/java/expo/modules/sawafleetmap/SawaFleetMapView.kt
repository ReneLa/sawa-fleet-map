package expo.modules.sawafleetmap

import android.content.Context
import android.util.Log
import android.widget.FrameLayout
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.model.MapStyleOptions
import expo.modules.sawafleetmap.R
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.CameraUpdateFactory
import android.view.View
import com.google.android.gms.maps.model.LatLng
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
// Add this import for EventDispatcher
import expo.modules.kotlin.viewevent.EventDispatcher

class SawaFleetMapView(
  context: Context,
  appContext: AppContext
) : ExpoView(context, appContext), OnMapReadyCallback {

  companion object {
    private const val TAG = "SawaFleetMapView"
  }

  // Add EventDispatcher for onVehiclePress
  private val onVehiclePress by EventDispatcher()

  // Use local map styling instead of Google Cloud Map ID
  private val mapView: MapView = MapView(context)
  private var googleMap: GoogleMap? = null
  private var fleetMapManager: FleetMapManager? = null
  private var floatingActionToolbar: FloatingActionToolbar? = null
  private var isMapReady: Boolean = false
  private var pendingVehicles: List<Map<String, Any>>? = null
  private var polylinesById: MutableMap<String, com.google.android.gms.maps.model.Polyline> = mutableMapOf()
  private var polylinesBySegmentId: MutableMap<String, MutableList<com.google.android.gms.maps.model.Polyline>> = mutableMapOf()
  private var coordinatesBySegmentId: MutableMap<String, List<LatLng>> = mutableMapOf() // Store coordinates for arrow generation
  private var arrowMarkersById: MutableMap<String, MutableList<com.google.android.gms.maps.model.Marker>> = mutableMapOf()
  private var selectedVehicleId: String? = null
  private var highlightedSegmentId: String? = null
  private var currentMapStyleType: Int = 1 // 1 = Google default, 2 = Custom style
  private var activeStatusFilter: String? = null // "green", "yellow", "red", or null for all
  private var allVehicles: List<Map<String, Any>> = emptyList() // Store all vehicles for filtering
  private var modalHeight: Float = 0f // Height of modal covering the map (in dp)

  // Track last fitted vehicle IDs to prevent continuous auto-zoom
  private var lastFittedVehicleIds: Set<String> = emptySet()

  // Default location (Kigali, Rwanda - good for fleet management)
  private val defaultLocation = LatLng(-1.9441, 30.0619)
  
  /**
   * Get API key from Android manifest
   */
  private fun getApiKey(): String {
    return try {
      val applicationInfo = context.packageManager.getApplicationInfo(
        context.packageName,
        android.content.pm.PackageManager.GET_META_DATA
      )
      applicationInfo.metaData?.getString("com.google.android.geo.API_KEY") ?: "api-key"
    } catch (e: Exception) {
      Log.e(TAG, "Error getting API key: ${e.message}")
      "api-key"
    }
  }
  
  init {
      // Create a container for the map and toolbar
      val container = FrameLayout(context)
      
      // Add the MapView to the container
      container.addView(mapView)
      
      // Add the container to this view
      addView(container)
      
      // Initialize the map
      mapView.onCreate(null)
      mapView.getMapAsync(this)
      
      Log.d(TAG, "FleetMapView initialized")
  }

  override fun onMapReady(map: GoogleMap) {
    googleMap = map
    
    // Get API key from module
    val apiKey = getApiKey()
    
    // Initialize fleet map manager
    fleetMapManager = FleetMapManager(
        context,
        apiKey
    )
    fleetMapManager?.setViewReference(this)

    // Get the module reference and set it up for event emission
    val module = appContext.legacyModule<SawaFleetMapModule>()
    if (module != null) {
      // Set the module reference in the FleetMapManager for event emission
      fleetMapManager?.setModuleReference(module)
      Log.d(TAG, "Module reference set for event emission")
    } else {
      Log.e(TAG, "SawaFleetMapModule not available")
    }
    
    fleetMapManager?.setGoogleMap(map, mapView)
    Log.d(TAG, "FleetMapManager created and map set")
    
    // Initialize floating action toolbar with guaranteed visibility
    floatingActionToolbar = FloatingActionToolbar(context, map)
    val toolbarView = floatingActionToolbar?.getView()

    if (toolbarView != null) {
        // Add toolbar to the main container with proper layout parameters
        val container = getChildAt(0) as FrameLayout
        Log.d(TAG, "📍 Container found: ${container.javaClass.simpleName}")

        val layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.END
            marginEnd = (16 * context.resources.displayMetrics.density).toInt()
        }

        // Add toolbar to container and keep it visible by default
        if (toolbarView.parent == null) {
            container.addView(toolbarView, layoutParams)
            Log.d(TAG, "✅ Toolbar added to container")
        }
        
        toolbarView.visibility = View.VISIBLE
        toolbarView.alpha = 1.0f
        
        Log.d(TAG, "✅ Toolbar added and visible by default")
        Log.d(TAG, "📍 Position: center-right, marginEnd=16dp")
        
    } else {
        Log.e(TAG, "❌ Failed to get toolbar view from FloatingActionToolbar")
    }
    
    // Configure map settings
    setupMapConfiguration(map, currentMapStyleType)
    
    // Set initial camera position with tilt as default
    val tiltedCameraPosition = com.google.android.gms.maps.model.CameraPosition.Builder()
        .target(defaultLocation)
        .zoom(11f)
        .tilt(15f)  // Medium view tilt for zoom 11
        .bearing(0f)
        .build()
    map.moveCamera(com.google.android.gms.maps.CameraUpdateFactory.newCameraPosition(tiltedCameraPosition))
    
    Log.d(TAG, "🗺️ Google Map ready and configured with smooth tilt system")
    isMapReady = true

    // Apply any vehicles that arrived before readiness
    pendingVehicles?.let { queued ->
        if (queued.isNotEmpty()) {
            Log.d(TAG, "Applying queued vehicles (${queued.size}) after map ready")
            fleetMapManager?.updateVehicles(queued, object : expo.modules.kotlin.Promise {
                override fun resolve(value: Any?) { Log.d(TAG, "Queued vehicles applied: $value") }
                override fun reject(code: String, message: String?, cause: Throwable?) {
                    Log.e(TAG, "Failed to apply queued vehicles: $message")
                }
            })
        }
        pendingVehicles = null
    }
    
    // Notify JavaScript that map is ready
    Log.d(TAG, "📡 Map ready - events will be handled through module definition")
  }

  private fun setupMapConfiguration(map: GoogleMap, styleType: Int) {
    // Apply React Native map settings
    map.uiSettings.apply {
        isCompassEnabled = false
        isMyLocationButtonEnabled = false
        isZoomControlsEnabled = false // Disable default zoom controls since we have custom ones
        isScrollGesturesEnabled = true
        isZoomGesturesEnabled = true
        isTiltGesturesEnabled = true  // Enable tilt gestures
        isRotateGesturesEnabled = false
    }
    map.isBuildingsEnabled = false
    map.isTrafficEnabled = false
    map.isIndoorEnabled = false
    map.mapType = GoogleMap.MAP_TYPE_NORMAL

    // Set minimum zoom level to 5
    map.setMinZoomPreference(5f)

    // Completely disable user location features
    map.isMyLocationEnabled = false
    map.uiSettings.isMyLocationButtonEnabled = false
    
    // Add camera change listener to log zoom levels and emit to JavaScript
    map.setOnCameraMoveListener {
        val currentZoom = map.cameraPosition.zoom
        val formattedZoom = String.format("%.2f", currentZoom)
        
        // Log to native console
        Log.d(TAG, "🗺️ Map zoom level: $formattedZoom")
        
        // Log zoom change to native console (this will be visible in React Native DevTools)
        Log.d(TAG, "🔍 ZOOM_EVENT: level=${formattedZoom}, raw=${currentZoom}, time=${System.currentTimeMillis()}")
    }

    // Apply map style based on styleType
    applyMapStyle(map, styleType)

    Log.d(TAG, "Map configuration applied with styleType: $styleType")
  }

  private fun applyMapStyle(map: GoogleMap, styleType: Int) {
    if (styleType == 1) {
      // Google's default map style - clear any custom styling
      map.setMapStyle(null)
      Log.d(TAG, "✅ Applied Google default map style")
      return
    }

    // Custom Google Maps style from raw resource (styleType == 2)
    try {
        val style = MapStyleOptions.loadRawResourceStyle(context, R.raw.fleet_map_style)
        val success = map.setMapStyle(style)
        if (success) {
            Log.d(TAG, "✅ Applied custom map style from raw resource")
        } else {
            Log.w(TAG, "⚠️ Failed to apply custom map style from raw resource")
        }
    } catch (e: Exception) {
        Log.e(TAG, "❌ Error applying custom map style from resource: ${e.message}")
    }
  }

  fun setMapStyle(styleType: Int) {
    currentMapStyleType = styleType
    googleMap?.let { map ->
      applyMapStyle(map, styleType)
    }
  }

  /**
   * Emit vehicle press event directly from the view - FIXED VERSION
   */
  fun emitVehiclePressEvent(vehicleData: Map<String, Any>) {
    Log.d(TAG, "📡 emitVehiclePressEvent called with: $vehicleData")
    // Use EventDispatcher instead of module reference
    onVehiclePress(vehicleData)
    Log.d(TAG, "✅ Vehicle press event emitted via EventDispatcher")
  }

  /**
   * Update vehicles on the map
   */
  fun updateVehicles(vehicles: List<Map<String, Any>>) {
      Log.d(TAG, "📥 Android: updateVehicles called with ${vehicles.size} vehicles")
      
      // Store all vehicles for filtering
      allVehicles = vehicles
      
      // Apply filter and update
      applyFilterAndUpdate()
  }

  /**
   * Set active status filter
   */
  fun setActiveStatusFilter(filter: String?) {
      Log.d(TAG, "🔍 Android: Setting activeStatus filter to: $filter")
      activeStatusFilter = filter
      
      // Re-apply filter with current vehicles
      if (allVehicles.isNotEmpty()) {
          applyFilterAndUpdate()
      }
  }

  /**
   * Apply status filter and update vehicles on map
   */
  private fun applyFilterAndUpdate() {
      val filteredVehicles = if (activeStatusFilter == null) {
          // No filter - show all vehicles
          Log.d(TAG, "🔍 No filter - showing all ${allVehicles.size} vehicles")
          allVehicles
      } else {
          // Apply filter based on status
          val filtered = allVehicles.filter { vehicle ->
              val status = (vehicle["status"] as? String ?: "active").lowercase()
              val online = vehicle["online"] as? Boolean ?: true
              
              val shouldShow = when (activeStatusFilter) {
                  "green" -> {
                      // Green = active/moving vehicles (must be online)
                      online && (status == "active" || status == "moving")
                  }
                  "yellow" -> {
                      // Yellow = stopped/idle vehicles (must be online)
                      online && (status == "idle" || status == "stopped")
                  }
                  "red" -> {
                      // Red = offline vehicles
                      !online || status == "offline"
                  }
                  else -> true
              }
              
              if (shouldShow) {
                  Log.d(TAG, "  ✅ Including: ${vehicle["numberPlate"]} (status: $status, online: $online)")
              } else {
                  Log.d(TAG, "  ❌ Filtering out: ${vehicle["numberPlate"]} (status: $status, online: $online)")
              }
              
              shouldShow
          }
          
          Log.d(TAG, "🔍 Filter '$activeStatusFilter' - showing ${filtered.size}/${allVehicles.size} vehicles")
          filtered
      }
      
      // Update map with filtered vehicles
      if (!isMapReady || fleetMapManager == null) {
          Log.d(TAG, "Map not ready yet, queueing ${filteredVehicles.size} filtered vehicles")
          pendingVehicles = filteredVehicles
          return
      }

      // Check if vehicle set actually changed before auto-fitting
      val currentVehicleIds = filteredVehicles.mapNotNull { it["id"] as? String }.toSet()
      val vehiclesChanged = currentVehicleIds != lastFittedVehicleIds

      if (vehiclesChanged) {
          // Auto-fit camera to show all filtered vehicles only when vehicles change
          fitCameraToVehicles(filteredVehicles)
          lastFittedVehicleIds = currentVehicleIds
          Log.d(TAG, "Android: Vehicle set changed, auto-fitted camera to ${filteredVehicles.size} vehicles")
      }

      fleetMapManager?.updateVehicles(filteredVehicles, object : expo.modules.kotlin.Promise {
          override fun resolve(value: Any?) {
              Log.d(TAG, "✅ Vehicles updated on map: $value")
          }

          override fun reject(code: String, message: String?, cause: Throwable?) {
              Log.e(TAG, "❌ Failed to update vehicles: $message")
          }
      })
  }

  /**
   * Focus on a specific vehicle
   */
  fun focusVehicle(vehicleId: String) {
      fleetMapManager?.focusVehicle(vehicleId, object : expo.modules.kotlin.Promise {
          override fun resolve(value: Any?) {
              Log.d(TAG, "Focused on vehicle: $vehicleId")
          }
          
          override fun reject(code: String, message: String?, cause: Throwable?) {
              Log.e(TAG, "Failed to focus vehicle: $message")
          }
      })
  }

  // MapView lifecycle methods
  fun onStart() {
      mapView.onStart()
  }

  fun onResume() {
      mapView.onResume()
  }

  fun onPause() {
      mapView.onPause()
  }

  fun onStop() {
      mapView.onStop()
  }

  fun onDestroy() {
      mapView.onDestroy()
      fleetMapManager?.cleanup()
      floatingActionToolbar?.cleanup()
      Log.d(TAG, "SawaFleetMapView destroyed")
  }

  fun onLowMemory() {
      mapView.onLowMemory()
  }

  /**
   * Update polylines on the map - segment-based approach
   * Only draws polylines when a vehicle is selected
   */
  fun updatePolylines(polylines: List<Map<String, Any>>) {
      if (!isMapReady || googleMap == null) {
          Log.d(TAG, "Map not ready yet, polylines will be added when map is ready")
          return
      }

      // Clear existing polylines
      clearAllPolylines()

      // Only draw polylines if a vehicle is selected
      if (selectedVehicleId == null) {
          Log.d(TAG, "No vehicle selected, not drawing polylines")
          return
      }

      // Add new polylines with segment-based coloring
      for (polylineData in polylines) {
          val id = polylineData["id"] as? String ?: continue
          val segmentId = polylineData["segment_id"] as? String ?: continue
          val highlighted = polylineData["highlighted"] as? Boolean ?: false
          @Suppress("UNCHECKED_CAST")
          val coordinatesArray = polylineData["coordinates"] as? List<Map<String, Any>> ?: continue

          // Parse coordinates from array format
          val coordinates = parseCoordinatesFromArray(coordinatesArray)
          if (coordinates.isEmpty()) continue

          // Determine color based on highlight status
          // Using OKLCH colors converted to hex:
          // oklch(72.3% 0.219 149.579) → #3DC9A4 (cyan-teal for normal polyline)
          // oklch(54.6% 0.245 262.881) → #7C5DD9 (purple for highlighted segment)
          val isHighlighted = highlighted || segmentId == highlightedSegmentId
          val color = if (isHighlighted) {
              // Purple for highlighted segment
              android.graphics.Color.parseColor("#7C5DD9")
          } else {
              // Cyan-teal for normal polyline
              android.graphics.Color.parseColor("#3DC9A4")
          }

          // Create smooth polyline with rounded edges and optimal visual width
          val baseWidth = 8f // Increased for better visual appeal
          val highlightedWidth = baseWidth + 2f // Add 2px for highlighted segment
          val polylineOptions = com.google.android.gms.maps.model.PolylineOptions()
              .addAll(coordinates)
              .width(if (isHighlighted) highlightedWidth else baseWidth)
              .color(color)
              .geodesic(true)
              .startCap(com.google.android.gms.maps.model.RoundCap()) // Rounded start cap
              .endCap(com.google.android.gms.maps.model.RoundCap()) // Rounded end cap
              .jointType(com.google.android.gms.maps.model.JointType.ROUND) // Rounded joints for smooth curves
              .zIndex(if (isHighlighted) 1000f else 100f) // Higher z-index for highlighted segments

          val polyline = googleMap?.addPolyline(polylineOptions)
          if (polyline != null) {
              polylinesById[id] = polyline
              
              // Track by segment ID for highlighting
              if (!polylinesBySegmentId.containsKey(segmentId)) {
                  polylinesBySegmentId[segmentId] = mutableListOf()
              }
              polylinesBySegmentId[segmentId]?.add(polyline)
              
              // Store coordinates for this segment (for arrow generation when highlighting)
              coordinatesBySegmentId[segmentId] = coordinates
              
              // Add directional arrows ONLY to highlighted segments to show vehicle movement direction
              if (isHighlighted) {
                  addDirectionalArrows(segmentId, coordinates, isHighlighted)
              }
              
              Log.d(TAG, "Android: Added polyline $id for segment $segmentId (highlighted: ${highlighted || segmentId == highlightedSegmentId})")
          }
      }
  }

  private fun parseCoordinatesFromArray(coordinatesArray: List<Map<String, Any>>): List<LatLng> {
      return coordinatesArray.mapNotNull { coordDict ->
          try {
              val lat = coordDict["latitude"] as? Double ?: return@mapNotNull null
              val lng = coordDict["longitude"] as? Double ?: return@mapNotNull null
              LatLng(lat, lng)
          } catch (e: Exception) {
              null
          }
      }
  }

  /**
   * Add directional arrow icons along a polyline path (only for highlighted segments)
   */
  private fun addDirectionalArrows(segmentId: String, coordinates: List<LatLng>, isHighlighted: Boolean) {
      if (coordinates.size < 2) return
      
      // Calculate the number of arrows based on segment length
      // Place an arrow every ~150 meters or at least 3 arrows per segment for better direction indication
      val arrowInterval = maxOf(2, coordinates.size / 4)
      val arrows = mutableListOf<com.google.android.gms.maps.model.Marker>()
      
      for (i in arrowInterval until coordinates.size step arrowInterval) {
          val from = coordinates[i - 1]
          val to = coordinates[i]
          
          // Calculate the bearing (direction) from 'from' to 'to'
          val bearing = calculateBearing(from, to)
          
          // Place arrow at the midpoint between from and to for better road alignment
          val midLat = (from.latitude + to.latitude) / 2
          val midLng = (from.longitude + to.longitude) / 2
          val position = LatLng(midLat, midLng)
          
          // Create arrow icon with distinctive color
          val arrowIcon = createArrowIcon(isHighlighted)
          val markerOptions = com.google.android.gms.maps.model.MarkerOptions()
              .position(position)
              .icon(arrowIcon)
              .anchor(0.5f, 0.5f)
              .rotation(bearing.toFloat())
              .flat(true)
              .zIndex(1001f) // Always on top
          
          googleMap?.addMarker(markerOptions)?.let { marker ->
              arrows.add(marker)
          }
      }
      
      // Store arrows for this segment
      arrowMarkersById[segmentId] = arrows
      Log.d(TAG, "Android: Added ${arrows.size} directional arrows for highlighted segment $segmentId")
  }

  /**
   * Calculate bearing between two points
   */
  private fun calculateBearing(from: LatLng, to: LatLng): Double {
      val lat1 = Math.toRadians(from.latitude)
      val lat2 = Math.toRadians(to.latitude)
      val dLon = Math.toRadians(to.longitude - from.longitude)
      
      val y = Math.sin(dLon) * Math.cos(lat2)
      val x = Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon)
      
      val bearing = Math.toDegrees(Math.atan2(y, x))
      return (bearing + 360) % 360
  }

  /**
   * Create an arrow icon for the polyline direction indicator
   * Uses bright yellow/orange color for maximum visibility against both polyline colors
   */
  private fun createArrowIcon(isHighlighted: Boolean): com.google.android.gms.maps.model.BitmapDescriptor {
      // Create a larger arrow shape for better visibility
      val size = if (isHighlighted) 48 else 42 // Increased from 32/28
      val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
      val canvas = android.graphics.Canvas(bitmap)
      
      // Use bright yellow/orange for maximum visibility - stands out against both cyan and purple
      // Using a vibrant orange-yellow: #FFB300 (Material Amber 700)
      val arrowColor = android.graphics.Color.parseColor("#FFB300")
      
      // Draw arrow shape (triangle pointing UP since rotation will align it)
      val paint = android.graphics.Paint().apply {
          color = arrowColor
          isAntiAlias = true
          style = android.graphics.Paint.Style.FILL
          setShadowLayer(3f, 0f, 0f, android.graphics.Color.argb(128, 0, 0, 0)) // Drop shadow
      }
      
      val path = android.graphics.Path()
      val centerX = size / 2f
      val centerY = size / 2f
      val arrowLength = size * 0.65f
      val arrowWidth = size * 0.45f
      
      // Triangle pointing UP (will be rotated to match bearing)
      path.moveTo(centerX, centerY - arrowLength / 2) // Tip of arrow (top)
      path.lineTo(centerX - arrowWidth / 2, centerY + arrowLength / 2) // Bottom left
      path.lineTo(centerX + arrowWidth / 2, centerY + arrowLength / 2) // Bottom right
      path.close()
      
      canvas.drawPath(path, paint)
      
      // Add dark outline for contrast and definition
      paint.style = android.graphics.Paint.Style.STROKE
      paint.strokeWidth = 2.5f
      paint.color = android.graphics.Color.parseColor("#FF8F00") // Darker orange outline
      paint.clearShadowLayer()
      canvas.drawPath(path, paint)
      
      return com.google.android.gms.maps.model.BitmapDescriptorFactory.fromBitmap(bitmap)
  }

  /**
   * Highlight segments with a specific segment_id, center camera, and animate
   */
  fun highlightSegment(segmentId: String?) {
      highlightedSegmentId = segmentId
      
      // Clear all existing arrows first
      for (arrows in arrowMarkersById.values) {
          for (arrow in arrows) {
              arrow.remove()
          }
      }
      arrowMarkersById.clear()
      
      // Reset all polylines to normal color first
      // Using OKLCH colors converted to hex:
      // oklch(72.3% 0.219 149.579) → #3DC9A4 (cyan-teal for normal polyline)
      // oklch(54.6% 0.245 262.881) → #7C5DD9 (purple for highlighted segment)
      for ((currentSegmentId, polylines) in polylinesBySegmentId) {
          val isHighlighted = currentSegmentId == segmentId
          val color = if (isHighlighted) {
              android.graphics.Color.parseColor("#7C5DD9") // Purple for highlighted
          } else {
              android.graphics.Color.parseColor("#3DC9A4") // Cyan-teal for normal route
          }
          val baseWidth = 8f // Smooth visual width
          val highlightedWidth = baseWidth + 2f // Add 2px for highlighted segment
          val width = if (isHighlighted) highlightedWidth else baseWidth
          
          for (polyline in polylines) {
              polyline.color = color
              polyline.width = width
              polyline.zIndex = if (isHighlighted) 1000f else 100f // Higher z-index for highlighted segments
          }
          
          // Add arrows to the highlighted segment
          if (isHighlighted) {
              val coordinates = coordinatesBySegmentId[currentSegmentId]
              if (coordinates != null && coordinates.isNotEmpty()) {
                  addDirectionalArrows(currentSegmentId, coordinates, true)
                  Log.d(TAG, "Android: Added arrows to highlighted segment $currentSegmentId")
              }
          }
      }
      
      // Center camera on the highlighted segment if one is provided
      if (segmentId != null) {
          centerCameraOnSegment(segmentId)
          Log.d(TAG, "Android: Highlighted segment $segmentId")
      } else {
          Log.d(TAG, "Android: Cleared segment highlighting")
      }
  }
  
  /**
   * Center camera on a specific segment and start pulse animation
   */
  private fun centerCameraOnSegment(segmentId: String) {
      val segmentPolylines = polylinesBySegmentId[segmentId] ?: return
      if (segmentPolylines.isEmpty()) return
      
      // Calculate the bounds of all polylines in this segment
      val boundsBuilder = com.google.android.gms.maps.model.LatLngBounds.Builder()
      var hasPoints = false
      
      for (polyline in segmentPolylines) {
          for (point in polyline.points) {
              boundsBuilder.include(point)
              hasPoints = true
          }
      }
      
      if (hasPoints) {
          val bounds = boundsBuilder.build()
          val padding = 200 // Padding in pixels around the segment
          
          // Create camera update to fit the segment in view
          val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newLatLngBounds(bounds, padding)
          
          googleMap?.animateCamera(cameraUpdate, 1500, object : com.google.android.gms.maps.GoogleMap.CancelableCallback {
              override fun onFinish() {
                  // Start pulse animation after camera movement completes
                  startSegmentPulseAnimation(segmentId)
                  Log.d(TAG, "✅ Camera centered on segment $segmentId and pulse animation started")
              }
              override fun onCancel() {
                  Log.d(TAG, "⚠️ Camera animation to segment $segmentId was cancelled")
              }
          })
          
          Log.d(TAG, "🎯 Centering camera on highlighted segment: $segmentId")
      }
  }
  
  /**
   * Start pulse animation for highlighted segment
   */
  private fun startSegmentPulseAnimation(segmentId: String) {
      val segmentPolylines = polylinesBySegmentId[segmentId] ?: return
      if (segmentPolylines.isEmpty()) return
      
      // Create a subtle pulse animation by cycling the width
      val pulseHandler = android.os.Handler(android.os.Looper.getMainLooper())
      var pulseCount = 0
      val maxPulses = 6 // Pulse 3 times (up and down)
      val baseWidth = 10f // Base width + 2px as specified (8px + 2px)
      val pulseWidth = baseWidth + 3f // Additional 3px for pulse effect
      
      val pulseRunnable = object : Runnable {
          override fun run() {
              if (pulseCount >= maxPulses || highlightedSegmentId != segmentId) {
                  // Reset to normal highlighted state
                  for (polyline in segmentPolylines) {
                      polyline.width = baseWidth
                  }
                  return
              }
              
              // Alternate between base and pulse width for subtle effect
              val currentWidth = if (pulseCount % 2 == 0) pulseWidth else baseWidth
              
              for (polyline in segmentPolylines) {
                  polyline.width = currentWidth
              }
              
              pulseCount++
              pulseHandler.postDelayed(this, 400) // Pulse every 400ms for subtle effect
          }
      }
      
      // Start the pulse animation
      pulseHandler.post(pulseRunnable)
      Log.d(TAG, "🫀 Started pulse animation for segment: $segmentId")
  }


  /**
   * Clear all polylines and arrows from the map
   */
  private fun clearAllPolylines() {
      for (polyline in polylinesById.values) {
          polyline.remove()
      }
      polylinesById.clear()
      polylinesBySegmentId.clear()
      coordinatesBySegmentId.clear()
      
      // Clear all arrow markers
      for (arrows in arrowMarkersById.values) {
          for (arrow in arrows) {
              arrow.remove()
          }
      }
      arrowMarkersById.clear()
  }

  /**
   * Set selected vehicle and handle marker visibility with camera centering and event emission
   */
  fun setSelectedVehicle(vehicleId: String?) {
      selectedVehicleId = vehicleId
      
      if (vehicleId != null) {
          // Find the vehicle to center camera on it and get its data
          val vehicleData = findVehicleData(vehicleId)
          if (vehicleData != null) {
              // Center camera on the selected vehicle with zoom level 15 (close view)
              val lat = vehicleData["latitude"] as? Double
              val lng = vehicleData["longitude"] as? Double
              if (lat != null && lng != null) {
                  val targetLocation = LatLng(lat, lng)
                  val currentCamera = googleMap?.cameraPosition
                  val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newCameraPosition(
                      com.google.android.gms.maps.model.CameraPosition.builder()
                          .target(targetLocation)
                          .zoom(15.0f)
                          .bearing(currentCamera?.bearing ?: 0f)
                          .tilt(currentCamera?.tilt ?: 30f)
                          .build()
                  )
                  
                  // Apply the camera update
                  googleMap?.animateCamera(cameraUpdate, 1000, object : com.google.android.gms.maps.GoogleMap.CancelableCallback {
                      override fun onFinish() {
                          // If modalHeight is set, offset the camera to account for the modal
                          if (modalHeight > 0) {
                              // Convert dp to pixels
                              val offsetPx = modalHeight * context.resources.displayMetrics.density
                              // Calculate offset: move camera DOWN by half the modal height (in pixels)
                              // This shifts the marker UP on screen, centering it in the visible area above the modal
                              val offsetY = offsetPx / 2.0f
                              val scrollUpdate = com.google.android.gms.maps.CameraUpdateFactory.scrollBy(0f, offsetY)
                              
                              // Apply the scroll offset
                              googleMap?.animateCamera(scrollUpdate, 300, null)
                              
                              Log.d(TAG, "Android: Centered camera on selected vehicle: $vehicleId at ($lat, $lng) with modal offset: ${offsetY}px")
                          } else {
                              Log.d(TAG, "Android: Centered camera on selected vehicle: $vehicleId at ($lat, $lng)")
                          }
                      }
                      
                      override fun onCancel() {
                          Log.d(TAG, "Android: Camera animation cancelled for vehicle: $vehicleId")
                      }
                  })
              }
              
              // Send vehicle press event to mimic marker tap behavior
              val eventData = createVehicleEventData(vehicleData, "select")
              emitVehiclePressEvent(eventData)
              Log.d(TAG, "Android: Sent vehicle select event for UI-driven selection: $vehicleId")
          }
          
          // Hide all other markers except the selected one and isolate it
          fleetMapManager?.isolateMarker(vehicleId)
          fleetMapManager?.setMarkerVisibility(vehicleId, true)
          Log.d(TAG, "Android: Showing only selected vehicle: $vehicleId")
          
          // Polylines will be shown when updatePolylines is called with data
          Log.d(TAG, "Android: Vehicle selected, polylines will be shown when data is provided: $vehicleId")
      } else {
          // Vehicle deselected - zoom back to medium view (11.0) and show all markers
          val mediumZoom = 11.0f
          val currentCamera = googleMap?.cameraPosition
          val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newCameraPosition(
              com.google.android.gms.maps.model.CameraPosition.builder()
                  .target(currentCamera?.target ?: defaultLocation)
                  .zoom(mediumZoom)
                  .bearing(currentCamera?.bearing ?: 0f)
                  .tilt(15f) // Medium view tilt
                  .build()
          )
          googleMap?.animateCamera(cameraUpdate, 1000, null)
          Log.d(TAG, "Android: Zoomed back to medium view (zoom: $mediumZoom) on vehicle deselection")
          
          // Show all markers and clear polylines
          fleetMapManager?.restoreMarkers()
          fleetMapManager?.showAllMarkers()
          clearAllPolylines()
          Log.d(TAG, "Android: Showing all markers and clearing polylines")
          
          // Send vehicle press event to mimic marker tap behavior
          val eventData = mapOf(
              "id" to "",
              "action" to "deselect",
              "vehicle" to emptyMap<String, Any>()
          )
          emitVehiclePressEvent(eventData)
          Log.d(TAG, "Android: Sent vehicle deselect event for UI-driven deselection")
      }
  }
  
  /**
   * Find vehicle data by ID from the last vehicles update
   */
  private fun findVehicleData(vehicleId: String): Map<String, Any>? {
      // We need to get vehicle data from the FleetMapManager
      // For now, we'll get it from the current vehicles in the manager
      return fleetMapManager?.getCurrentVehicleData(vehicleId)
  }
  
  /**
   * Create vehicle event data for emission
   */
  private fun createVehicleEventData(vehicle: Map<String, Any>, action: String): Map<String, Any> {
      return mapOf(
          "id" to (vehicle["id"] as? String ?: ""),
          "action" to action,
          "vehicle" to vehicle
      )
  }

  /**
   * Set modal height for camera offset calculation
   */
  fun setModalHeight(height: Float) {
      modalHeight = height
      Log.d(TAG, "Android: Modal height set to $height dp")
  }

  /**
   * Helper method to fit camera to show all vehicles
   */
  private fun fitCameraToVehicles(vehicles: List<Map<String, Any>>) {
      if (vehicles.isEmpty()) {
          Log.d(TAG, "Android: No vehicles to fit camera to")
          return
      }

      val map = googleMap ?: run {
          Log.d(TAG, "Android: Map not ready for camera fit")
          return
      }

      // Extract all valid coordinates
      val coordinates = mutableListOf<com.google.android.gms.maps.model.LatLng>()
      for (vehicle in vehicles) {
          val lat = vehicle["latitude"] as? Double
          val lng = vehicle["longitude"] as? Double
          if (lat != null && lng != null) {
              coordinates.add(com.google.android.gms.maps.model.LatLng(lat, lng))
          }
      }

      if (coordinates.isEmpty()) {
          Log.d(TAG, "Android: No valid coordinates found in vehicles")
          return
      }

      // If only one vehicle, center on it with a default zoom
      if (coordinates.size == 1) {
          val cameraPosition = com.google.android.gms.maps.model.CameraPosition.Builder()
              .target(coordinates[0])
              .zoom(15.0f)
              .build()
          map.animateCamera(com.google.android.gms.maps.CameraUpdateFactory.newCameraPosition(cameraPosition))
          Log.d(TAG, "Android: Centered camera on single vehicle")
          return
      }

      // Create bounds from all coordinates
      val boundsBuilder = com.google.android.gms.maps.model.LatLngBounds.Builder()
      for (coordinate in coordinates) {
          boundsBuilder.include(coordinate)
      }
      val bounds = boundsBuilder.build()

      // Animate camera to fit bounds with padding
      val padding = (80 * context.resources.displayMetrics.density).toInt()
      val cameraUpdate = com.google.android.gms.maps.CameraUpdateFactory.newLatLngBounds(bounds, padding)
      map.animateCamera(cameraUpdate)

      Log.d(TAG, "Android: Fitted camera to ${coordinates.size} vehicles")
  }

}