import ExpoModulesCore
import GoogleMaps
import GoogleMapsUtils
import UIKit

// Extension to create UIColor from hex string
extension UIColor {
    convenience init?(hex: String) {
        let r, g, b, a: CGFloat
        
        if hex.hasPrefix("#") {
            let start = hex.index(hex.startIndex, offsetBy: 1)
            let hexColor = String(hex[start...])
            
            if hexColor.count == 6 {
                let scanner = Scanner(string: hexColor)
                var hexNumber: UInt64 = 0
                
                if scanner.scanHexInt64(&hexNumber) {
                    r = CGFloat((hexNumber & 0xff0000) >> 16) / 255
                    g = CGFloat((hexNumber & 0x00ff00) >> 8) / 255
                    b = CGFloat(hexNumber & 0x0000ff) / 255
                    a = 1.0
                    
                    self.init(red: r, green: g, blue: b, alpha: a)
                    return
                }
            }
        }
        
        return nil
    }
}

public class SawaFleetMapView: ExpoView {
  private var mapView: GMSMapView!
  private let onMapReady = EventDispatcher()
  private let onVehiclePress = EventDispatcher()
  private let onZoomChange = EventDispatcher()
  private var vehicles: [Dictionary<String, Any>] = []
  private var allVehicles: [Dictionary<String, Any>] = [] // Store all vehicles for filtering
  private var activeStatusFilter: String? = nil // "green", "yellow", "red", or nil for all
  private var markersById: [String: GMSMarker] = [:]
  private var clusterManager: ClusterManager?
  private var vehicleCalloutView: VehicleCalloutView?
  private var polylinesById: [String: GMSPolyline] = [:]
  private var polylinesBySegmentId: [String: [GMSPolyline]] = [:]
  private var coordinatesBySegmentId: [String: [(latitude: Double, longitude: Double)]] = [:] // Store coordinates for arrow generation
  private var arrowMarkersById: [String: [GMSMarker]] = [:]
  private var selectedVehicleId: String?
  private var lastAppliedSelectedVehicleId: String?
  private var highlightedSegmentId: String?
  private var currentMapStyleType: Int = 1 // 1 = Google default, 2 = Custom style
  private var modalHeight: CGFloat = 0 // Height of modal covering the map (in points)
  // Hold incoming polyline data until the map is ready
  private var pendingPolylines: [Dictionary<String, Any>] = []
  
  // Track active marker for select/deselect behavior
  private var activeMarkerId: String?
  // Debounce camera-driven side effects (e.g., during highlight centering)
  private var cameraLockUntil: TimeInterval = 0

  // Track last fitted vehicle IDs to prevent continuous auto-zoom
  private var lastFittedVehicleIds: Set<String> = []

  // Floating Action Toolbar (always visible, right side)
  private var zoomInFAB: UIButton!
  private var zoomOutFAB: UIButton!
  private var mapTypeFAB: UIButton!
  private var locationFAB: UIButton!
  private var toolbarConstraints: [NSLayoutConstraint] = []
  
  public override func didUpdateReactSubviews() {
    // React Native subviews are not supported
  }
  
  public override func layoutSubviews() {
    super.layoutSubviews()
    
    if mapView == nil {
      setupMapView()
      setupFloatingActionToolbar()
    }
  }
  
  private func setupMapView() {
    // Initialize map with default camera position (Kigali, Rwanda)
    let camera = GMSCameraPosition.camera(withLatitude: -1.9441, longitude: 30.0619, zoom: 11.0)
    mapView = GMSMapView(frame: bounds)
    mapView.camera = camera
    mapView.delegate = self
    
    // Apply map styling based on defaultMap prop (default: 1 = Google default)
    applyMapStyle(styleType: currentMapStyleType)
    
    // Disable UI controls for clean look
    mapView.settings.zoomGestures = true
    mapView.settings.scrollGestures = true
    mapView.settings.rotateGestures = true
    mapView.settings.tiltGestures = true
    mapView.settings.compassButton = false
    mapView.settings.myLocationButton = false
    mapView.settings.indoorPicker = false
    
    // Set minimum zoom level (iOS doesn't have a setter for minZoom)
    // The minimum zoom is handled by the cluster manager
    
    // Initialize cluster manager with proper event handling
    clusterManager = ClusterManager(mapView: mapView) { [weak self] vehicleData in
        self?.handleVehiclePress(vehicleData: vehicleData)
    }
    
    // Initialize callout view
    vehicleCalloutView = VehicleCalloutView(mapView: mapView)
    
    addSubview(mapView)
    mapView.translatesAutoresizingMaskIntoConstraints = false
    NSLayoutConstraint.activate([
      mapView.topAnchor.constraint(equalTo: topAnchor),
      mapView.leadingAnchor.constraint(equalTo: leadingAnchor),
      mapView.trailingAnchor.constraint(equalTo: trailingAnchor),
      mapView.bottomAnchor.constraint(equalTo: bottomAnchor)
    ])
    
    // Notify that map is ready
    onMapReady([:])

    // Apply any props that may have arrived before the map was ready
    if !vehicles.isEmpty {
      updateVehicles(vehicles: vehicles)
    }
    if !pendingPolylines.isEmpty {
      updatePolylines(polylines: pendingPolylines)
      pendingPolylines.removeAll()
    }
    if let selectedId = selectedVehicleId {
      setSelectedVehicle(vehicleId: selectedId)
    }
    if let segmentId = highlightedSegmentId {
      highlightSegment(segmentId: segmentId)
    }
  }
  
  // MARK: - Vehicle Press Event Handling
  
  private func handleVehiclePress(vehicleData: [String: Any]) {
    print("📡 iOS handleVehiclePress called with: \(vehicleData)")
    
    // Extract vehicle information
    guard let vehicle = vehicleData["vehicle"] as? [String: Any],
          let vehicleId = vehicle["id"] as? String else {
        print("❌ iOS: Invalid vehicle data structure")
        return
    }
    
    // Check if this is the same marker being tapped again
    if activeMarkerId == vehicleId {
        // Same marker tapped again - deselect
        activeMarkerId = nil
        print("iOS: Same vehicle marker tapped again, clearing active state: \(vehicleId)")
        
        // Create deselect event data
        let eventData = createVehicleEventData(vehicle: vehicle, action: "deselect")
        onVehiclePress(eventData)
    } else {
        // New marker tapped - select
        activeMarkerId = vehicleId
        print("iOS: New vehicle marker clicked: \(vehicleId)")
        
        // Create select event data
        let eventData = createVehicleEventData(vehicle: vehicle, action: "select")
        onVehiclePress(eventData)
    }
  }
  
  private func createVehicleEventData(vehicle: [String: Any], action: String) -> [String: Any] {
    return [
        "id": vehicle["id"] as? String ?? "",
        "action": action,
        "vehicle": vehicle
    ]
  }
  
  private func setupFloatingActionToolbar() {
    // Zoom In FAB
    zoomInFAB = createFAB(title: "Zoom In", icon: "plus", backgroundColor: UIColor.white)
    zoomInFAB.addTarget(self, action: #selector(zoomIn), for: .touchUpInside)
    zoomInFAB.alpha = 1.0
    zoomInFAB.isHidden = false
    
    // Zoom Out FAB
    zoomOutFAB = createFAB(title: "Zoom Out", icon: "minus", backgroundColor: UIColor.white)
    zoomOutFAB.addTarget(self, action: #selector(zoomOut), for: .touchUpInside)
    zoomOutFAB.alpha = 1.0
    zoomOutFAB.isHidden = false
    
    // Map Type FAB
    mapTypeFAB = createFAB(title: "Map Type", icon: "map", backgroundColor: UIColor.white)
    mapTypeFAB.addTarget(self, action: #selector(switchMapType), for: .touchUpInside)
    mapTypeFAB.alpha = 1.0
    mapTypeFAB.isHidden = false
    
    // Location FAB
    locationFAB = createFAB(title: "My Location", icon: "location", backgroundColor: UIColor.white)
    locationFAB.addTarget(self, action: #selector(centerOnLocation), for: .touchUpInside)
    locationFAB.alpha = 1.0
    locationFAB.isHidden = false
    
    // Add to view hierarchy AFTER mapView to ensure they're on top
    addSubview(zoomInFAB)
    addSubview(zoomOutFAB)
    addSubview(mapTypeFAB)
    addSubview(locationFAB)
    
    // Setup constraints
    setupToolbarConstraints()
    
    print("✅ iOS Toolbar visible by default")
  }
  
  private func createFAB(title: String, icon: String, backgroundColor: UIColor) -> UIButton {
    let button = UIButton(type: .system)
    button.translatesAutoresizingMaskIntoConstraints = false
    button.backgroundColor = backgroundColor
    button.tintColor = UIColor.black
    button.layer.cornerRadius = 24
    button.layer.shadowColor = UIColor.black.cgColor
    button.layer.shadowOffset = CGSize(width: 0, height: 1)
    button.layer.shadowOpacity = 0.12
    button.layer.shadowRadius = 2.5
    button.layer.borderWidth = 1
    button.layer.borderColor = UIColor(white: 1.0, alpha: 0.9).cgColor
    
    // Set icon
    let config = UIImage.SymbolConfiguration(pointSize: 18, weight: .medium)
    let image = UIImage(systemName: icon, withConfiguration: config)
    button.setImage(image, for: .normal)
    
    // Add accessibility
    button.accessibilityLabel = title
    
    // Debug: Add border to make button visible during development
    // button.layer.borderWidth = 1.0
    // button.layer.borderColor = UIColor.red.cgColor
    
    return button
  }
  
  private func setupToolbarConstraints() {
    // Position buttons at center height instead of bottom
    // locationFAB is centered, others stack above and below
    NSLayoutConstraint.activate([
      locationFAB.widthAnchor.constraint(equalToConstant: 48),
      locationFAB.heightAnchor.constraint(equalToConstant: 48),
      locationFAB.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -16),
      locationFAB.centerYAnchor.constraint(equalTo: centerYAnchor, constant: 0)
    ])

    NSLayoutConstraint.activate([
      zoomOutFAB.widthAnchor.constraint(equalToConstant: 48),
      zoomOutFAB.heightAnchor.constraint(equalToConstant: 48),
      zoomOutFAB.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -16),
      zoomOutFAB.topAnchor.constraint(equalTo: locationFAB.bottomAnchor, constant: 12)
    ])

    NSLayoutConstraint.activate([
      zoomInFAB.widthAnchor.constraint(equalToConstant: 48),
      zoomInFAB.heightAnchor.constraint(equalToConstant: 48),
      zoomInFAB.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -16),
      zoomInFAB.bottomAnchor.constraint(equalTo: locationFAB.topAnchor, constant: -12)
    ])

    NSLayoutConstraint.activate([
      mapTypeFAB.widthAnchor.constraint(equalToConstant: 48),
      mapTypeFAB.heightAnchor.constraint(equalToConstant: 48),
      mapTypeFAB.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -16),
      mapTypeFAB.bottomAnchor.constraint(equalTo: zoomInFAB.topAnchor, constant: -12)
    ])

    // Keep toolbar buttons hidden by default
    [zoomInFAB, zoomOutFAB, mapTypeFAB, locationFAB].forEach { btn in
      btn?.isHidden = false
      btn?.alpha = 1.0
    }
  }
  
  // Toolbar is hidden by default
  
  @objc func zoomIn() {
    let newZoom = min(mapView.camera.zoom + 1, mapView.maxZoom)
    mapView.animate(toZoom: newZoom)
  }
  
  @objc func zoomOut() {
    let newZoom = max(mapView.camera.zoom - 1, mapView.minZoom)
    mapView.animate(toZoom: newZoom)
  }
  
  @objc func switchMapType() {
    // Toggle only between normal and hybrid
    mapView.mapType = (mapView.mapType == .normal) ? .hybrid : .normal
  }
  
  @objc private func centerOnLocation() {
    // Enable user location if available
    mapView.isMyLocationEnabled = true
    
    if let userLocation = mapView.myLocation {
      let camera = GMSCameraPosition.camera(withTarget: userLocation.coordinate, zoom: 15.0)
      mapView.animate(to: camera)
    } else {
      print("iOS: User location not available")
    }
  }
  
  private func applyMapStyle(styleType: Int) {
    if styleType == 1 {
      // Google's default map style - clear any custom styling
      mapView.mapStyle = nil
      print("✅ Applied Google default map style")
      return
    }
    
    // Custom Waze/Snapchat-like light map style (styleType == 2)
    let mapStyle = """
    [
      {
        "featureType": "all",
        "elementType": "labels.text.fill",
        "stylers": [
          {
            "color": "#7c93a3"
          },
          {
            "lightness": -10
          }
        ]
      },
      {
        "featureType": "all",
        "elementType": "labels.text.stroke",
        "stylers": [
          {
            "color": "#ffffff"
          },
          {
            "lightness": 16
          }
        ]
      },
      {
        "featureType": "all",
        "elementType": "labels.icon",
        "stylers": [
          {
            "visibility": "off"
          }
        ]
      },
      {
        "featureType": "administrative",
        "elementType": "geometry.fill",
        "stylers": [
          {
            "color": "#fefefe"
          }
        ]
      },
      {
        "featureType": "administrative",
        "elementType": "geometry.stroke",
        "stylers": [
          {
            "color": "#c9c9c9"
          }
        ]
      },
      {
        "featureType": "landscape",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#f5f5f2"
          }
        ]
      },
      {
        "featureType": "landscape.man_made",
        "elementType": "geometry.fill",
        "stylers": [
          {
            "color": "#d0f1da"
          }
        ]
      },
      {
        "featureType": "poi.park",
        "elementType": "geometry.fill",
        "stylers": [
          {
            "color": "#d0f1da"
          }
        ]
      },
      {
        "featureType": "road",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#ffffff"
          }
        ]
      },
      {
        "featureType": "road.highway",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#f8f8f8"
          }
        ]
      },
      {
        "featureType": "road.highway",
        "elementType": "geometry.stroke",
        "stylers": [
          {
            "color": "#e9e9e9"
          }
        ]
      },
      {
        "featureType": "road.arterial",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#fefefe"
          }
        ]
      },
      {
        "featureType": "road.arterial",
        "elementType": "geometry.stroke",
        "stylers": [
          {
            "color": "#f0f0f0"
          }
        ]
      },
      {
        "featureType": "road.local",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#ffffff"
          }
        ]
      },
      {
        "featureType": "transit",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#e5e5e5"
          }
        ]
      },
      {
        "featureType": "water",
        "elementType": "geometry",
        "stylers": [
          {
            "color": "#c9d2dc"
          }
        ]
      },
      {
        "featureType": "water",
        "elementType": "geometry.fill",
        "stylers": [
          {
            "color": "#c9d2dc"
          }
        ]
      }
    ]
    """
    
    do {
      let style = try GMSMapStyle(jsonString: mapStyle)
      mapView.mapStyle = style
      print("✅ Applied custom map style")
    } catch {
      print("Error applying custom map style: \(error)")
    }
  }
  
  func setMapStyle(styleType: Int) {
    currentMapStyleType = styleType
    if mapView != nil {
      applyMapStyle(styleType: styleType)
    }
  }
  
  func setModalHeight(modalHeight: CGFloat) {
    self.modalHeight = modalHeight
    print("iOS: Modal height set to \(modalHeight) points")
  }
}

extension SawaFleetMapView: GMSMapViewDelegate {
  public func mapView(_ mapView: GMSMapView, didTapAt coordinate: CLLocationCoordinate2D) {
    // Hide callout when tapping elsewhere on the map
    vehicleCalloutView?.hideCallout()
  }
  
  public func mapView(_ mapView: GMSMapView, didTap marker: GMSMarker) -> Bool {
    // Check if this is a vehicle marker
    if let vehicleId = marker.userData as? String,
       let _ = vehicles.first(where: { ($0["id"] as? String) == vehicleId }) {
      // DISABLED: All callouts are disabled - hide any existing callouts
      vehicleCalloutView?.hideCallout()
      return true
    }
    
    // Only handle marker taps if clustering is not enabled
    // When clustering is enabled, the cluster manager handles this
    if clusterManager == nil {
      if let vehicleId = marker.userData as? String {
        // Find the vehicle data
        if let vehicle = vehicles.first(where: { ($0["id"] as? String) == vehicleId }) {
          // Isolate the marker automatically using cluster manager
          if let clusterManager = clusterManager {
            clusterManager.isolateMarker(vehicleId)
          }
          
          // Handle the vehicle press with proper event structure
          handleVehiclePress(vehicleData: ["vehicle": vehicle])
        }
      }
    }
    return false
  }
  
  public func mapView(_ mapView: GMSMapView, idleAt position: GMSCameraPosition) {
    // Skip side-effects while camera is programmatically animating for highlight
    if Date().timeIntervalSince1970 < cameraLockUntil { 
      print("iOS: Camera idle but lock active, skipping side-effects")
      return 
    }
    
    onZoomChange([
      "zoomLevel": position.zoom,
      "formattedZoom": String(format: "%.2f", position.zoom),
      "timestamp": Date().timeIntervalSince1970 * 1000
    ])
    
    // Notify cluster manager of zoom change for movement management
    clusterManager?.onZoomChanged(position.zoom)
  }
}

// MARK: - Public API Methods
extension SawaFleetMapView {

  
  func updateVehicles(vehicles: [Dictionary<String, Any>]) {
    print("📥 iOS: updateVehicles called with \(vehicles.count) vehicles")
    
    // Store all vehicles for filtering
    allVehicles = vehicles
    
    // Apply filter and update
    applyFilterAndUpdate()
  }

  func setActiveStatusFilter(activeStatus: String?) {
    print("🔍 iOS: Setting activeStatus filter to: \(activeStatus ?? "nil")")
    activeStatusFilter = activeStatus
    
    // Re-apply filter with current vehicles
    if !allVehicles.isEmpty {
      applyFilterAndUpdate()
    }
  }

  private func applyFilterAndUpdate() {
    let filteredVehicles: [Dictionary<String, Any>]
    
    if activeStatusFilter == nil {
      // No filter - show all vehicles
      print("🔍 iOS: No filter - showing all \(allVehicles.count) vehicles")
      filteredVehicles = allVehicles
    } else {
      // Apply filter based on status
      filteredVehicles = allVehicles.filter { vehicle in
        let status = (vehicle["status"] as? String ?? "active").lowercased()
        let online = vehicle["online"] as? Bool ?? true
        
        let shouldShow: Bool
        switch activeStatusFilter {
        case "green":
          // Green = active/moving vehicles (must be online)
          shouldShow = online && (status == "active" || status == "moving")
        case "yellow":
          // Yellow = stopped/idle vehicles (must be online)
          shouldShow = online && (status == "idle" || status == "stopped")
        case "red":
          // Red = offline vehicles
          shouldShow = !online || status == "offline"
        default:
          shouldShow = true
        }
        
        if shouldShow {
          let plate = vehicle["numberPlate"] as? String ?? "unknown"
          print("  ✅ Including: \(plate) (status: \(status), online: \(online))")
        } else {
          let plate = vehicle["numberPlate"] as? String ?? "unknown"
          print("  ❌ Filtering out: \(plate) (status: \(status), online: \(online))")
        }
        
        return shouldShow
      }
      
      print("🔍 iOS: Filter '\(activeStatusFilter ?? "")' - showing \(filteredVehicles.count)/\(allVehicles.count) vehicles")
    }
    
    // Store filtered vehicles
    self.vehicles = filteredVehicles

    // Defer until mapView is initialized to avoid IUO crash
    guard mapView != nil else {
      print("⚠️ iOS: Map not ready yet, vehicles stored for later")
      return
    }

    // Check if vehicle set actually changed before auto-fitting
    let currentVehicleIds = Set(filteredVehicles.compactMap { $0["id"] as? String })
    let vehiclesChanged = currentVehicleIds != lastFittedVehicleIds

    if vehiclesChanged {
      // Auto-fit camera to show all filtered vehicles only when vehicles change
      fitCameraToVehicles(filteredVehicles)
      lastFittedVehicleIds = currentVehicleIds
      print("iOS: Vehicle set changed, auto-fitted camera to \(filteredVehicles.count) vehicles")
    }

    // Use clustering if available, otherwise fall back to simple markers
    if let clusterManager = clusterManager {
      clusterManager.updateVehicles(filteredVehicles)
      print("✅ iOS: Filtered vehicles passed to cluster manager")
    } else {
      // Fallback to simple marker placement
      // Clear existing markers
      for marker in markersById.values {
        marker.map = nil
      }
      markersById.removeAll()
      
      // Add new markers
      for vehicle in vehicles {
        guard let id = vehicle["id"] as? String,
              let lat = vehicle["latitude"] as? Double,
              let lng = vehicle["longitude"] as? Double else { continue }
        
        let marker = GMSMarker(position: CLLocationCoordinate2D(latitude: lat, longitude: lng))
        // Show bottom callouts only when no vehicle is selected
        if selectedVehicleId == nil {
            marker.title = vehicle["name"] as? String ?? "Vehicle"
            marker.snippet = vehicle["numberPlate"] as? String
        } else {
            marker.title = ""
            marker.snippet = ""
        }
        marker.userData = id
        
        // Get vehicle status and heading
        let status = vehicle["status"] as? String ?? "ACTIVE"
        let heading = vehicle["heading"] as? Double ?? 0.0

        // Load icon asynchronously (supports URL-based icons with caching)
        if let clusterManager = clusterManager {
          clusterManager.loadCarMarkerIcon(for: vehicle, isLarge: mapView.camera.zoom >= 12.0) { [weak marker] carIcon in
            guard let marker = marker, let icon = carIcon else { return }
            marker.icon = icon
            marker.rotation = heading
            print("iOS SawaFleetMapView: Applied car marker with rotation \(heading)° for vehicle \(id)")
          }
        } else {
          // Fallback to colored default markers
          let color: UIColor = {
            switch status.uppercased() {
            case "ACTIVE": return .green
            case "IDLE": return .yellow
            case "STOPPED": return .orange
            case "OFFLINE": return .red
            default: return .green
            }
          }()
          marker.icon = GMSMarker.markerImage(with: color)
          marker.rotation = heading
          print("iOS SawaFleetMapView: Using default \(status) marker for vehicle \(id)")
        }
        
        // Apply marker visibility based on current selection state
        if let selectedVehicleId = selectedVehicleId {
          marker.map = (id == selectedVehicleId) ? mapView : nil
        } else {
          marker.map = mapView
        }
        
        markersById[id] = marker
      }
    }
  }
  
  func focusVehicle(vehicleId: String) {
    // Defer until map is ready
    guard mapView != nil else {
      selectedVehicleId = vehicleId
      return
    }
    if let clusterManager = clusterManager {
      clusterManager.focusVehicle(vehicleId)
    } else {
      // Fallback to simple marker focus
      guard let marker = markersById[vehicleId] else { return }
      mapView.selectedMarker = marker
      mapView.animate(toLocation: marker.position)
    }
  }
  
  
  func updatePolylines(polylines: [Dictionary<String, Any>]) {
    // Defer until map is ready
    guard mapView != nil else {
      pendingPolylines = polylines
      return
    }
    // Clear existing polylines
    clearAllPolylines()
    
    // Only draw polylines if a vehicle is selected
    guard selectedVehicleId != nil else {
      print("iOS: No vehicle selected, not drawing polylines")
      return
    }
    
    // Store the current highlighted segment ID before clearing
    let currentHighlightedSegment = highlightedSegmentId
    
    // Add new polylines with segment-based coloring
    for polylineData in polylines {
      guard let id = polylineData["id"] as? String,
            let segmentId = polylineData["segment_id"] as? String,
            let coordinatesArray = polylineData["coordinates"] as? [[String: Any]] else { continue }
      
      let highlighted = polylineData["highlighted"] as? Bool ?? false
      
      // Parse coordinates from array format
      let coordinates = parseCoordinatesFromArray(coordinatesArray)
      guard !coordinates.isEmpty else { continue }
      
      // Create polyline
      let path = GMSMutablePath()
      for coord in coordinates {
        path.add(CLLocationCoordinate2D(latitude: coord.latitude, longitude: coord.longitude))
      }
      
      let polyline = GMSPolyline(path: path)
      
      // Determine color and width based on highlight status with smooth rounded styling
      let isHighlighted = highlighted || segmentId == highlightedSegmentId
      let baseWidth: CGFloat = 5.0 // Reduced for cleaner appearance
      let highlightedWidth = baseWidth + 2.0 // Add 2px for highlighted segment
      
      // Using OKLCH colors converted to hex:
      // oklch(72.3% 0.219 149.579) → #3DC9A4 (cyan-teal for normal polyline)
      // oklch(54.6% 0.245 262.881) → #7C5DD9 (purple for highlighted segment)
      polyline.strokeColor = isHighlighted ? 
        UIColor(hex: "#7C5DD9") ?? UIColor.systemPurple : // Purple for highlighted
        UIColor(hex: "#3DC9A4") ?? UIColor.systemTeal // Cyan-teal for normal route
      polyline.strokeWidth = isHighlighted ? highlightedWidth : baseWidth
      polyline.geodesic = true
      polyline.zIndex = isHighlighted ? 1000 : 100 // Higher z-index for highlighted segments
      
      // Enable smooth rounded edges (iOS automatically uses rounded caps and joints)
      // The Google Maps SDK for iOS provides smooth rendering by default
      
      polyline.map = mapView
      polylinesById[id] = polyline
      
      // Track by segment ID for highlighting
      if polylinesBySegmentId[segmentId] == nil {
        polylinesBySegmentId[segmentId] = []
      }
      polylinesBySegmentId[segmentId]?.append(polyline)
      
      // Store coordinates for this segment (for arrow generation when highlighting)
      coordinatesBySegmentId[segmentId] = coordinates
      
      // Add directional arrows ONLY to highlighted segments to show vehicle movement direction
      if isHighlighted {
        addDirectionalArrows(segmentId: segmentId, coordinates: coordinates, isHighlighted: isHighlighted)
      }
      
      print("iOS: Added polyline \(id) for segment \(segmentId) (highlighted: \(isHighlighted))")
    }
    
    // Re-apply highlighting state after polylines are created
    // This ensures consistent highlighting even if highlightSegment was called before polylines existed
    if let segmentToHighlight = currentHighlightedSegment {
      print("iOS: Re-applying highlight to segment \(segmentToHighlight) after polylines updated")
      
      // Set camera lock to prevent auto-centering during re-application
      // This is just updating the visual state, not a user-initiated action
      cameraLockUntil = Date().timeIntervalSince1970 + 1.0
      
      // Re-trigger highlighting WITHOUT camera centering (lock prevents it)
      highlightSegment(segmentId: segmentToHighlight)
    }
  }
  
  private func parseCoordinatesFromArray(_ coordinatesArray: [[String: Any]]) -> [(latitude: Double, longitude: Double)] {
    var coordinates: [(latitude: Double, longitude: Double)] = []
    
    for coordDict in coordinatesArray {
      if let lat = coordDict["latitude"] as? Double,
         let lng = coordDict["longitude"] as? Double {
        coordinates.append((latitude: lat, longitude: lng))
      }
    }
    
    return coordinates
  }
  
  /**
   * Add directional arrow icons along a polyline path (only for highlighted segments)
   */
  private func addDirectionalArrows(segmentId: String, coordinates: [(latitude: Double, longitude: Double)], isHighlighted: Bool) {
    guard coordinates.count >= 2 else { return }
    
    // Calculate the number of arrows based on segment length
    // Place an arrow every ~150 meters or at least 3 arrows per segment for better direction indication
    let arrowInterval = max(2, coordinates.count / 4)
    var arrows: [GMSMarker] = []
    
    for i in stride(from: arrowInterval, to: coordinates.count, by: arrowInterval) {
      let from = CLLocationCoordinate2D(latitude: coordinates[i - 1].latitude, longitude: coordinates[i - 1].longitude)
      let to = CLLocationCoordinate2D(latitude: coordinates[i].latitude, longitude: coordinates[i].longitude)
      
      // Calculate the bearing (direction) from 'from' to 'to'
      let bearing = calculateBearing(from: from, to: to)
      
      // Place arrow at the midpoint between from and to for better road alignment
      let midLat = (from.latitude + to.latitude) / 2
      let midLng = (from.longitude + to.longitude) / 2
      let position = CLLocationCoordinate2D(latitude: midLat, longitude: midLng)
      
      // Create arrow icon with distinctive color
      let arrowIcon = createArrowIcon(isHighlighted: isHighlighted)
      let marker = GMSMarker(position: position)
      marker.icon = arrowIcon
      marker.groundAnchor = CGPoint(x: 0.5, y: 0.5)
      marker.rotation = bearing
      marker.isFlat = true
      marker.zIndex = 1001 // Always on top
      marker.map = mapView
      
      arrows.append(marker)
    }
    
    // Store arrows for this segment
    arrowMarkersById[segmentId] = arrows
    print("iOS: Added \(arrows.count) directional arrows for highlighted segment \(segmentId)")
  }
  
  /**
   * Calculate bearing between two points
   */
  private func calculateBearing(from: CLLocationCoordinate2D, to: CLLocationCoordinate2D) -> CLLocationDirection {
    let lat1 = from.latitude * .pi / 180.0
    let lat2 = to.latitude * .pi / 180.0
    let dLon = (to.longitude - from.longitude) * .pi / 180.0
    
    let y = sin(dLon) * cos(lat2)
    let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
    
    let bearing = atan2(y, x) * 180.0 / .pi
    return (bearing + 360.0).truncatingRemainder(dividingBy: 360.0)
  }
  
  /**
   * Create an arrow icon for the polyline direction indicator
   * Uses bright yellow/orange color for maximum visibility against both polyline colors
   */
  private func createArrowIcon(isHighlighted: Bool) -> UIImage {
    // Create a larger arrow shape for better visibility
    let size = isHighlighted ? CGSize(width: 36, height: 36) : CGSize(width: 32, height: 32)
    
    let renderer = UIGraphicsImageRenderer(size: size)
    let image = renderer.image { context in
      let ctx = context.cgContext
      
      // Use bright yellow/orange for maximum visibility - stands out against both cyan and purple
      // Using a vibrant orange-yellow: #FFB300 (Material Amber 700)
      let arrowColor = UIColor(hex: "#FFB300") ?? UIColor.orange
      let outlineColor = UIColor(hex: "#FF8F00") ?? UIColor.darkGray
      
      // Draw arrow shape (triangle pointing UP since rotation will align it)
      let centerX = size.width / 2.0
      let centerY = size.height / 2.0
      let arrowLength = size.width * 0.65
      let arrowWidth = size.height * 0.45
      
      let path = UIBezierPath()
      // Triangle pointing UP (will be rotated to match bearing)
      path.move(to: CGPoint(x: centerX, y: centerY - arrowLength / 2)) // Tip of arrow (top)
      path.addLine(to: CGPoint(x: centerX - arrowWidth / 2, y: centerY + arrowLength / 2)) // Bottom left
      path.addLine(to: CGPoint(x: centerX + arrowWidth / 2, y: centerY + arrowLength / 2)) // Bottom right
      path.close()
      
      // Add drop shadow
      ctx.setShadow(offset: CGSize(width: 0, height: 0), blur: 3.0, color: UIColor.black.withAlphaComponent(0.5).cgColor)
      
      // Fill with color
      ctx.setFillColor(arrowColor.cgColor)
      path.fill()
      
      // Remove shadow for outline
      ctx.setShadow(offset: .zero, blur: 0)
      
      // Add dark outline for contrast and definition
      ctx.setStrokeColor(outlineColor.cgColor)
      ctx.setLineWidth(2.5)
      path.stroke()
    }
    
    return image
  }
  
  /**
   * Highlight segments with a specific segment_id, center camera, and animate
   */
  func highlightSegment(segmentId: String?) {
    // Always store the highlighted segment ID for later application
    highlightedSegmentId = segmentId
    
    // Defer processing until map is ready
    guard mapView != nil else {
      print("iOS: Stored highlightedSegmentId=\(segmentId ?? "nil") for later application")
      return
    }
    
    // Clear all existing arrows first
    for (_, arrows) in arrowMarkersById {
      for arrow in arrows {
        arrow.map = nil
      }
    }
    arrowMarkersById.removeAll()
    
    // Reset all polylines to normal styling first
    for (currentSegmentId, polylines) in polylinesBySegmentId {
      let isHighlighted = currentSegmentId == segmentId
      // Using OKLCH colors converted to hex:
      // oklch(72.3% 0.219 149.579) → #3DC9A4 (cyan-teal for normal polyline)
      // oklch(54.6% 0.245 262.881) → #7C5DD9 (purple for highlighted segment)
      let color = isHighlighted ?
        UIColor(hex: "#7C5DD9") ?? UIColor.systemPurple : // Purple for highlighted
        UIColor(hex: "#3DC9A4") ?? UIColor.systemTeal // Cyan-teal for normal route
      let baseWidth: CGFloat = 5.0 // Reduced for cleaner appearance
      let highlightedWidth = baseWidth + 2.0 // Add 2px for highlighted segment
      let width: CGFloat = isHighlighted ? highlightedWidth : baseWidth
      
      for polyline in polylines {
        polyline.strokeColor = color
        polyline.strokeWidth = width
        polyline.zIndex = isHighlighted ? 1000 : 100 // Higher z-index for highlighted segments
      }
      
      // Add arrows to the highlighted segment
      if isHighlighted {
        if let coordinates = coordinatesBySegmentId[currentSegmentId], !coordinates.isEmpty {
          addDirectionalArrows(segmentId: currentSegmentId, coordinates: coordinates, isHighlighted: true)
          print("iOS: Added arrows to highlighted segment \(currentSegmentId)")
        }
      }
    }
    
    // Only center camera on the segment if it's a new highlight (not a re-application)
    // This prevents auto-centering when user is manually moving the map
    if let segmentId = segmentId {
      // Only center if the camera lock hasn't been set (meaning this is a user-initiated highlight)
      if Date().timeIntervalSince1970 >= cameraLockUntil {
        centerCameraOnSegment(segmentId)
        print("iOS: Highlighted and centered on segment \(segmentId)")
      } else {
        print("iOS: Highlighted segment \(segmentId) without camera centering (lock active)")
      }
    } else {
      print("iOS: Cleared segment highlighting")
    }
  }
  
  /**
   * Center camera on a specific segment and start pulse animation
   */
  private func centerCameraOnSegment(_ segmentId: String) {
    guard mapView != nil else { return }
    guard let segmentPolylines = polylinesBySegmentId[segmentId], !segmentPolylines.isEmpty else { return }
    
    // Calculate the bounds of all polylines in this segment
    var bounds = GMSCoordinateBounds()
    var hasPoints = false
    
    for polyline in segmentPolylines {
      if let path = polyline.path {
        for i in 0..<path.count() {
          let coordinate = path.coordinate(at: i)
          bounds = bounds.includingCoordinate(coordinate)
          hasPoints = true
        }
      }
    }
    
    if hasPoints {
      // Create camera update to fit the segment in view with padding
      let cameraUpdate = GMSCameraUpdate.fit(bounds, withPadding: 100.0)
      
      // Lock camera handlers for duration of animation + a small buffer
      cameraLockUntil = Date().timeIntervalSince1970 + 2.0
      CATransaction.begin()
      CATransaction.setAnimationDuration(1.5)
      CATransaction.setCompletionBlock {
        // Start pulse animation after camera movement completes
        self.startSegmentPulseAnimation(segmentId)
        print("✅ Camera centered on segment \(segmentId) and pulse animation started")
      }
      
      mapView.animate(with: cameraUpdate)
      CATransaction.commit()
      
      print("🎯 Centering camera on highlighted segment: \(segmentId)")
    }
  }
  
  /**
   * Start pulse animation for highlighted segment
   */
  private func startSegmentPulseAnimation(_ segmentId: String) {
    guard let segmentPolylines = polylinesBySegmentId[segmentId], !segmentPolylines.isEmpty else { return }
    
    // Create a subtle pulse animation by cycling the width
    var pulseCount = 0
    let maxPulses = 6 // Pulse 3 times (up and down)
    let baseWidth: CGFloat = 7.0 // Base width + 2px as specified (5px + 2px)
    let pulseWidth: CGFloat = baseWidth + 3.0 // Additional 3px for pulse effect
    
    let _ = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: true) { timer in
      if pulseCount >= maxPulses || self.highlightedSegmentId != segmentId {
        // Reset to normal highlighted state
        for polyline in segmentPolylines {
          polyline.strokeWidth = baseWidth
        }
        timer.invalidate()
        return
      }
      
      // Alternate between base and pulse width for subtle effect
      let currentWidth = (pulseCount % 2 == 0) ? pulseWidth : baseWidth
      
      for polyline in segmentPolylines {
        polyline.strokeWidth = currentWidth
      }
      
      pulseCount += 1
    }
    
    print("🫀 Started pulse animation for segment: \(segmentId)")
  }


  /**
   * Clear all polylines and arrows from the map
   */
  private func clearAllPolylines() {
    for polyline in polylinesById.values {
      polyline.map = nil
    }
    polylinesById.removeAll()
    polylinesBySegmentId.removeAll()
    coordinatesBySegmentId.removeAll()
    
    // Clear all arrow markers
    for (_, arrows) in arrowMarkersById {
      for arrow in arrows {
        arrow.map = nil
      }
    }
    arrowMarkersById.removeAll()
  }
  
  func setSelectedVehicle(vehicleId: String?) {
    // Treat empty strings as nil to avoid phantom selections from JS side
    let normalizedVehicleId: String? = {
      guard let value = vehicleId, !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
        return nil
      }
      return value
    }()

    selectedVehicleId = normalizedVehicleId

    // Defer until map is ready
    guard mapView != nil else { return }

    // Skip if we already applied the same selection (prevents camera jumps on each re-render)
    if lastAppliedSelectedVehicleId == normalizedVehicleId {
      return
    }

    let previousSelection = lastAppliedSelectedVehicleId
    lastAppliedSelectedVehicleId = normalizedVehicleId
    
    if let vehicleId = normalizedVehicleId {
      // Find the vehicle to center camera on it
      if let vehicle = vehicles.first(where: { ($0["id"] as? String) == vehicleId }) {
        // Center camera on the selected vehicle with zoom level 15 (close view)
        if let lat = vehicle["latitude"] as? Double,
           let lng = vehicle["longitude"] as? Double {
          let targetLocation = CLLocationCoordinate2D(latitude: lat, longitude: lng)

          // Check if we're already close to this location to avoid unnecessary animations
          let currentLocation = mapView.camera.target
          let distance = GMSGeometryDistance(currentLocation, targetLocation)

          // Only animate if we're more than 100 meters away OR zoom level is significantly different
          let zoomDifference = abs(mapView.camera.zoom - 15.0)
          let desiredZoom: Float = 15.0
          let baseCameraPosition = GMSCameraPosition(
            target: targetLocation,
            zoom: desiredZoom,
            bearing: mapView.camera.bearing,
            viewingAngle: mapView.camera.viewingAngle
          )
          let baseCameraUpdate = GMSCameraUpdate.setCamera(baseCameraPosition)

          let shouldAnimateCamera = distance > 100 || zoomDifference > 1.0 || modalHeight > 0

          if shouldAnimateCamera {
            CATransaction.begin()
            CATransaction.setAnimationDuration(0.5) // Faster animation
            CATransaction.setCompletionBlock { [weak self] in
              guard let self = self else { return }
              self.applyModalCameraOffset(for: targetLocation)
            }

            self.mapView.animate(with: baseCameraUpdate)
            CATransaction.commit()
          } else {
            mapView.animate(with: baseCameraUpdate)
            DispatchQueue.main.async { [weak self] in
              self?.applyModalCameraOffset(for: targetLocation)
            }
          }

          if modalHeight > 0 {
            print("iOS: Centering camera on selected vehicle: \(vehicleId) at (\(lat), \(lng)) with modal compensation: \(modalHeight/2.0)pt")
          } else if shouldAnimateCamera {
            print("iOS: Centered camera on selected vehicle: \(vehicleId) at (\(lat), \(lng))")
          } else {
            print("iOS: Vehicle \(vehicleId) already in view, minimal camera update applied")
          }
        }
      }
      
      // Handle marker visibility for both clustering and simple markers
      if let clusterManager = clusterManager {
        // Use cluster manager for marker visibility and isolation
        clusterManager.isolateMarker(vehicleId)
        clusterManager.setMarkerVisibility(selectedVehicleId: vehicleId, showOnlySelected: true)
      } else {
        // Handle simple markers
        for (id, marker) in markersById {
          marker.map = (id == vehicleId) ? mapView : nil
        }
      }
      
      // Polylines will be shown when updatePolylines is called with data
      print("iOS: Vehicle selected, polylines will be shown when data is provided: \(vehicleId)")
      
      // Send vehicle press event to mimic marker tap behavior
      if let vehicle = vehicles.first(where: { ($0["id"] as? String) == vehicleId }) {
        let eventData = createVehicleEventData(vehicle: vehicle, action: "select")
        onVehiclePress(eventData)
        print("iOS: Sent vehicle select event for UI-driven selection: \(vehicleId)")
      }
      
    } else {
      // If there was no previously applied selection, avoid resetting camera/markers unnecessarily
      guard previousSelection != nil else {
        clusterManager?.setMarkerVisibility(selectedVehicleId: "", showOnlySelected: false)
        return
      }

      // Vehicle deselected - zoom back to medium view (11.0) and show all markers
      let mediumZoom: Float = 11.0
      let cameraUpdate = GMSCameraUpdate.setCamera(
        GMSCameraPosition(target: mapView.camera.target, zoom: mediumZoom, bearing: mapView.camera.bearing, viewingAngle: mapView.camera.viewingAngle)
      )
      mapView.animate(with: cameraUpdate)
      print("iOS: Zoomed back to medium view (zoom: \(mediumZoom)) on vehicle deselection")
      
      // Show all markers and clear polylines
      if let clusterManager = clusterManager {
        // Use cluster manager to restore all markers
        clusterManager.restoreMarkers()
        clusterManager.setMarkerVisibility(selectedVehicleId: "", showOnlySelected: false)
      } else {
        // Handle simple markers
        for marker in markersById.values {
          marker.map = mapView
        }
      }
      clearAllPolylines()
      print("iOS: Showing all markers and clearing polylines")
      
      // Send vehicle press event to mimic marker tap behavior
      let eventData: [String: Any] = [
        "id": "",
        "action": "deselect",
        "vehicle": [:]
      ]
      onVehiclePress(eventData)
      print("iOS: Sent vehicle deselect event for UI-driven deselection")
    }
  }
  
  private func applyModalCameraOffset(for targetLocation: CLLocationCoordinate2D) {
    guard modalHeight > 0 else { return }
    guard mapView != nil else { return }

    // Clamp offset to a reasonable portion of the screen height to avoid extreme jumps
    let rawOffsetY = modalHeight / 2.0
    let maxAllowedOffset = bounds.height * 0.45
    let offsetY = min(rawOffsetY, maxAllowedOffset)

    let projection = mapView.projection
    let targetPoint = projection.point(for: targetLocation)
    let shiftedPoint = CGPoint(x: targetPoint.x, y: targetPoint.y + offsetY)
    let offsetCoordinate = projection.coordinate(for: shiftedPoint)

    CATransaction.begin()
    CATransaction.setAnimationDuration(0.28)
    mapView.animate(toLocation: offsetCoordinate)
    CATransaction.commit()

    print("iOS: Applied modal camera offset of \(offsetY)pt (raw: \(rawOffsetY)pt)")
  }
  
  func cleanup() {
    vehicleCalloutView?.cleanup()
    clusterManager?.cleanup()
    clusterManager = nil
    lastAppliedSelectedVehicleId = nil

    // Clean up polylines
    clearAllPolylines()
  }

  // Helper method to fit camera to show all vehicles
  private func fitCameraToVehicles(_ vehicles: [Dictionary<String, Any>]) {
    guard !vehicles.isEmpty else {
      print("iOS: No vehicles to fit camera to")
      return
    }

    // Extract all valid coordinates
    var coordinates: [CLLocationCoordinate2D] = []
    for vehicle in vehicles {
      if let lat = vehicle["latitude"] as? Double,
         let lng = vehicle["longitude"] as? Double {
        coordinates.append(CLLocationCoordinate2D(latitude: lat, longitude: lng))
      }
    }

    guard coordinates.count > 0 else {
      print("iOS: No valid coordinates found in vehicles")
      return
    }

    // If only one vehicle, center on it with a default zoom
    if coordinates.count == 1 {
      let camera = GMSCameraPosition.camera(withTarget: coordinates[0], zoom: 15.0)
      mapView.animate(to: camera)
      print("iOS: Centered camera on single vehicle")
      return
    }

    // Create bounds from all coordinates
    var bounds = GMSCoordinateBounds()
    for coordinate in coordinates {
      bounds = bounds.includingCoordinate(coordinate)
    }

    // Animate camera to fit bounds with padding
    let padding: CGFloat = 80.0
    let cameraUpdate = GMSCameraUpdate.fit(bounds, withPadding: padding)
    mapView.animate(with: cameraUpdate)

    print("iOS: Fitted camera to \(coordinates.count) vehicles")
  }


  

  

}


