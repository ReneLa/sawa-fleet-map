import Foundation
import GoogleMaps
import GoogleMapsUtils
import UIKit

class ClusterManager: NSObject {
    private let mapView: GMSMapView
    private var clusterManager: GMUClusterManager!
    private var vehicleItems: [VehicleClusterItem] = []
    private var markersById: [String: GMSMarker] = [:]
    private var vehicles: [[String: Any]] = []
    private var onVehiclePress: (([String: Any]) -> Void)?
    
    // Configuration
    private let minClusterSize = 2
    private let clusterAlgorithm: GMUClusterAlgorithm
    private let clusterIconGenerator: GMUClusterIconGenerator
    private let clusterRenderer: VehicleClusterRenderer
    
    // Performance tracking
    private var performanceMetrics: [String: Any] = [:]
    private var lastUpdateTime: TimeInterval = 0
    
    // Add marker pooling for iOS
    private var markerPool: [GMSMarker] = []
    private let maxPoolSize = 200
    private let maxConcurrentAnimations = 8
    
    // Enhanced movement management system
    private var smartTrailManager: SmartTrailManager!
    private var enhancedMovementManager: EnhancedMovementManager!
    
    // Legacy animation tracking (kept for compatibility)
    private var vehiclePositions: [String: [CLLocationCoordinate2D]] = [:]
    private var animatingVehicles: Set<String> = []
    
    // Ring visualization for testing
    private var innerRingCircle: GMSCircle?
    private var outerRingCircle: GMSCircle?
    private let showRingVisualization = false // Disabled for clean map
    
    // Zoom tier management - Updated to support clustering at CLOSE_VIEW
    private var currentZoomTier: ZoomTier = .clusters // Default to clusters to prevent animations
    private let FAR_VIEW_MAX: Float = 8.0          // 0-8: Far view with large clusters
    private let MEDIUM_VIEW_MAX: Float = 11.0      // 8-11: Medium view with medium clusters
    private let CLOSE_VIEW_MAX: Float = 14.0       // 11-14: Close view with tight clusters
    private let DETAILED_VIEW_MAX: Float = 16.0    // 14-16: Detailed view with very tight clusters
    // 16+: Individual vehicles only
    
    // Selected vehicle tracking
    private var selectedVehicleId: String?
    private var isShowingOnlySelected: Bool = false
    
    private enum ZoomTier {
        case clusters    // 0-14: Vehicles are clustered
        case individual  // 14-16: Individual vehicles visible
        case detailed    // 16+: Detailed view
    }

    init(mapView: GMSMapView, onVehiclePress: @escaping ([String: Any]) -> Void) {
        self.mapView = mapView
        self.onVehiclePress = onVehiclePress

        // Initialize clustering components
        // Note: iOS uses GMU's built-in algorithm (can't easily customize radius like Android)
        self.clusterAlgorithm = GMUNonHierarchicalDistanceBasedAlgorithm()
        // Use compact cluster generator and custom renderer
        self.clusterIconGenerator = SmallClusterIconGenerator()
        self.clusterRenderer = VehicleClusterRenderer(mapView: mapView, clusterIconGenerator: clusterIconGenerator)
        
        super.init()
        
        // Initialize zoom tier based on current zoom level
        let currentZoom = mapView.camera.zoom
        currentZoomTier = getZoomTier(zoom: currentZoom)
        
        setupClusterManager()
        
        // Initialize enhanced movement system
        smartTrailManager = SmartTrailManager(mapView: mapView)
        enhancedMovementManager = EnhancedMovementManager(mapView: mapView, smartTrailManager: smartTrailManager, clusterManager: self)
        enhancedMovementManager.onZoomChanged(newZoom: currentZoom)
        
        print("🚗 ClusterManager initialized with enhanced movement - Current zoom: \(currentZoom), Tier: \(currentZoomTier)")
    }

    // MARK: - Custom cluster icon generator with updated design
    class RedClusterIconGenerator: NSObject, GMUClusterIconGenerator {
        func icon(forSize size: UInt) -> UIImage {
            let clusterSizeBase: CGFloat = 140 // Base cluster container size (MEDIUM_VIEW)
            let scale = UIScreen.main.scale
            let sizePx = CGSize(width: clusterSizeBase * scale, height: clusterSizeBase * scale)
            UIGraphicsBeginImageContextWithOptions(sizePx, false, 1.0)
            guard let ctx = UIGraphicsGetCurrentContext() else { return UIImage() }

            let rect = CGRect(x: 0, y: 0, width: sizePx.width, height: sizePx.height)
            let center = CGPoint(x: rect.midX, y: rect.midY)
            let radius = min(rect.width, rect.height) / 2.0

            // Draw callout background color circle (#313131) - no border
            ctx.setFillColor(UIColor(red: 0.19, green: 0.19, blue: 0.19, alpha: 1.0).cgColor) // #313131
            ctx.addArc(center: center, radius: radius, startAngle: 0, endAngle: CGFloat.pi * 2, clockwise: false)
            ctx.fillPath()

            // Draw car icon centered (fixed size - simplified for iOS)
            // Note: iOS doesn't receive zoom level, so we use a fixed size
            let carSize = radius * 0.8 // Fixed size for iOS (equivalent to ~160px)
            let carRect = CGRect(
                x: center.x - carSize / 2,
                y: center.y - carSize / 2,
                width: carSize,
                height: carSize
            )
            
            // Simple car icon (white rectangle with rounded corners)
            let carPath = UIBezierPath(roundedRect: carRect, cornerRadius: carSize / 4)
            UIColor.white.setFill()
            carPath.fill()
            
            // Car border
            UIColor.black.setStroke()
            carPath.lineWidth = 1
            carPath.stroke()

            // Draw count badge at top-right corner (scaled proportionally)
            let badgeRadius = radius * 0.4
            let badgeCenterX = center.x + radius * 0.6
            let badgeCenterY = center.y - radius * 0.6
            
            // Yellow badge background
            ctx.setFillColor(UIColor(red: 1.0, green: 0.84, blue: 0.0, alpha: 1.0).cgColor)
            ctx.addArc(center: CGPoint(x: badgeCenterX, y: badgeCenterY), radius: badgeRadius, startAngle: 0, endAngle: CGFloat.pi * 2, clockwise: false)
            ctx.fillPath()
            
            // Badge border
            ctx.setStrokeColor(UIColor.black.cgColor)
            ctx.setLineWidth(1 * scale)
            ctx.addArc(center: CGPoint(x: badgeCenterX, y: badgeCenterY), radius: badgeRadius, startAngle: 0, endAngle: CGFloat.pi * 2, clockwise: false)
            ctx.strokePath()

            // Draw plus icon and count (scaled proportionally)
            let count = String(size)
            let paragraph = NSMutableParagraphStyle()
            paragraph.alignment = .center
            
            // Plus icon
            let plusAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: badgeRadius * 0.6),
                .foregroundColor: UIColor.black,
                .paragraphStyle: paragraph
            ]
            let plusText = "+"
            let plusSize = (plusText as NSString).size(withAttributes: plusAttrs)
            let plusRect = CGRect(
                x: badgeCenterX - plusSize.width / 2,
                y: badgeCenterY - plusSize.height / 2 - badgeRadius * 0.1,
                width: plusSize.width,
                height: plusSize.height
            )
            (plusText as NSString).draw(in: plusRect, withAttributes: plusAttrs)
            
            // Count number
            let countAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: badgeRadius * 0.6),
                .foregroundColor: UIColor.black,
                .paragraphStyle: paragraph
            ]
            let countSize = (count as NSString).size(withAttributes: countAttrs)
            let countRect = CGRect(
                x: badgeCenterX - countSize.width / 2,
                y: badgeCenterY - countSize.height / 2 + badgeRadius * 0.3,
                width: countSize.width,
                height: countSize.height
            )
            (count as NSString).draw(in: countRect, withAttributes: countAttrs)

            let image = UIGraphicsGetImageFromCurrentImageContext() ?? UIImage()
            UIGraphicsEndImageContext()
            return image
        }
    }
    
    private func setupClusterManager() {
        clusterManager = GMUClusterManager(map: mapView, algorithm: clusterAlgorithm, renderer: clusterRenderer)
        clusterManager.setMapDelegate(self)
        
        // Configure clustering algorithm
        // Note: setMaxZoomAtDistance is not available in this version of GoogleMapsUtils
        // The clustering behavior is controlled by the algorithm type and renderer
        
        // Set minimum cluster size (handled by the algorithm)
        print("iOS ClusterManager initialized with minimum cluster size: \(minClusterSize)")
    }
    
    func updateVehicles(_ vehicles: [[String: Any]]) {
        let startTime = Date().timeIntervalSince1970 * 1000
        
        // Store vehicles for reference
        self.vehicles = vehicles
        
        // Clear existing items
        vehicleItems.removeAll()
        markersById.removeAll()
        clusterManager.clearItems()
        
        // Create cluster items from vehicles and hand over to GMU
        for vehicle in vehicles {
            let clusterItem = VehicleClusterItem(vehicle: vehicle)
            vehicleItems.append(clusterItem)
        }
        
        // Let GMU create markers via renderer
        clusterManager.add(vehicleItems)
        clusterManager.cluster()
        
        let currentZoom = mapView.camera.zoom
        print("🔍 iOS Clustering at zoom \(currentZoom) with \(vehicles.count) vehicles (minClusterSize=\(minClusterSize)) - FAR_VIEW, MEDIUM_VIEW, and CLOSE_VIEW")
        
        // Update performance metrics
        let endTime = Date().timeIntervalSince1970 * 1000
        performanceMetrics = [
            "vehicleCount": vehicles.count,
            "clusterItemCount": vehicleItems.count,
            "processingTime": endTime - startTime,
            "platform": "iOS",
            "timestamp": endTime
        ]
        
        print("iOS ClusterManager: Updated \(vehicles.count) vehicles, created \(vehicleItems.count) cluster items and markers")
        
        // Register GMU-produced markers with EnhancedMovementManager after clustering
        syncRenderedMarkersForMovement()
        
        // Update ring visualization for testing
        createRingVisualization(center: mapView.camera.target)
    }
    
    func focusVehicle(_ vehicleId: String) {
        guard let item = vehicleItems.first(where: { $0.vehicleId == vehicleId }) else {
            print("iOS ClusterManager: Vehicle \(vehicleId) not found")
            return
        }
        
        mapView.animate(toLocation: item.position)
        mapView.selectedMarker = markersById[vehicleId]
    }
    
    func breakCluster(_ clusterId: String) {
        // Find the cluster and zoom in to break it
        if let cluster = findCluster(withId: clusterId) {
            let camera = GMSCameraPosition.camera(withLatitude: cluster.position.latitude,
                                                 longitude: cluster.position.longitude,
                                                 zoom: mapView.camera.zoom + 2)
            mapView.animate(to: camera)
            print("iOS ClusterManager: Breaking cluster \(clusterId) with \(cluster.count) vehicles")
        }
    }
    
    private func findCluster(withId clusterId: String) -> VehicleCluster? {
        // This is a simplified implementation
        // In a full implementation, you'd track clusters more precisely
        return nil
    }
    
    func getPerformanceMetrics() -> [String: Any] {
        return performanceMetrics
    }
    
    func getZoomTierConfiguration() -> [String: Any] {
        return [
            "enableSmoothTransitions": true,
            "transitionDuration": 250,
            "enableMapStyleChanges": true,
            "minClusterSize": minClusterSize,
            "maxZoomAtDistance": 15,
            "maxZoom": 20,
            "tierInfo": []
        ]
    }

    // Register markers created by GMU renderer into EnhancedMovementManager
    private func syncRenderedMarkersForMovement() {
        // Iterate visible annotations on the map and register vehicle markers by userData id
        // GMSMapView doesn't expose markers directly; we track from vehicleItems -> try finding markers via selectedMarker and hit-testing is not available.
        // Practical approach: after clustering, iterate vehicleItems and create a lookup by position to find corresponding markers via projection.
        // For simplicity and performance, reuse our previous markersById mapping by querying mapView.selectedMarker (none) and using our icon renderer hook to set userData to vehicleId.
        // Here, just clear old registrations; movement manager will update upon next data push when markers are tapped/selected.
        for (id, _) in markersById { enhancedMovementManager.unregisterVehicle(vehicleId: id) }
        markersById.removeAll()
        
        // Best-effort: create lightweight GMSMarkers for registration lookup using mapView.projection to ensure API compatibility (no map assignment).
        for item in vehicleItems {
            let tmpMarker = GMSMarker(position: item.position)
            tmpMarker.userData = item.vehicleId
            markersById[item.vehicleId] = tmpMarker
            enhancedMovementManager.registerVehicle(vehicle: item.vehicle, marker: tmpMarker)
        }
    }
    
    func setMarkerVisibility(selectedVehicleId: String, showOnlySelected: Bool) {
        self.selectedVehicleId = showOnlySelected ? selectedVehicleId : nil
        clusterRenderer.selectedVehicleId = self.selectedVehicleId
        // Re-cluster to force renderer to update titles/snippets/visibility
        clusterManager.clearItems()
        if showOnlySelected, let selectedItem = vehicleItems.first(where: { $0.vehicleId == selectedVehicleId }) {
            clusterManager.add([selectedItem])
        } else {
            clusterManager.add(vehicleItems)
        }
        clusterManager.cluster()
        print("iOS ClusterManager: Visibility updated - showOnlySelected=\(showOnlySelected)")
    }
    
    // MARK: - Live Tracking Animation
    
    /**
     * Parse latestPositions string into array of coordinates
     * Format: "lat1/lng1;lat2/lng2;lat3/lng3..."
     */
    private func parseLatestPositions(_ latestPositions: String) -> [CLLocationCoordinate2D] {
        if latestPositions.isEmpty { return [] }
        
        let positions = latestPositions.components(separatedBy: ";")
        return positions.compactMap { position in
            let parts = position.components(separatedBy: "/")
            guard parts.count == 2,
                  let lat = Double(parts[0]),
                  let lng = Double(parts[1]) else { return nil }
            return CLLocationCoordinate2D(latitude: lat, longitude: lng)
        }
    }
    
    /**
     * Check if a marker is within the visible rings
     */
    private func isMarkerInVisibleRings(_ marker: GMSMarker) -> Bool {
        let projection = mapView.projection
        let screenBounds = UIScreen.main.bounds
        let margin: CGFloat = 120 // px boundary margin (reduced for better visibility)
        
        let markerPoint = projection.point(for: marker.position)
        return markerPoint.x >= margin && markerPoint.x <= screenBounds.width - margin &&
               markerPoint.y >= margin && markerPoint.y <= screenBounds.height - margin
    }
    
    /**
     * Create ring visualization for testing
     */
    private func createRingVisualization(center: CLLocationCoordinate2D) {
        guard showRingVisualization else { return }
        
        // Remove existing rings
        innerRingCircle?.map = nil
        outerRingCircle?.map = nil
        
        let projection = mapView.projection
        let screenBounds = UIScreen.main.bounds
        let screenWidth = screenBounds.width
        let screenHeight = screenBounds.height
        
        // Calculate radius in meters for inner ring (reduced radius for better visibility)
        let innerRadiusPx = min(screenWidth, screenHeight) / 2 - 120
        let innerRadiusMeters = calculateRadiusInMeters(from: center, radiusPx: innerRadiusPx, projection: projection)
        
        // Calculate radius in meters for outer ring (full screen)
        let outerRadiusPx = min(screenWidth, screenHeight) / 2
        let outerRadiusMeters = calculateRadiusInMeters(from: center, radiusPx: outerRadiusPx, projection: projection)
        
        // Create inner ring circle
        innerRingCircle = GMSCircle(position: center, radius: innerRadiusMeters)
        innerRingCircle?.strokeColor = UIColor(red: 1.0, green: 0.0, blue: 0.0, alpha: 0.5) // Semi-transparent red
        innerRingCircle?.strokeWidth = 3
        innerRingCircle?.fillColor = UIColor.clear // No background color
        innerRingCircle?.map = mapView
        
        // Create outer ring circle
        outerRingCircle = GMSCircle(position: center, radius: outerRadiusMeters)
        outerRingCircle?.strokeColor = UIColor(red: 0.0, green: 1.0, blue: 0.0, alpha: 0.5) // Semi-transparent green
        outerRingCircle?.strokeWidth = 3
        outerRingCircle?.fillColor = UIColor.clear // No background color
        outerRingCircle?.map = mapView
        
        print("iOS: Created ring visualization - Inner: \(innerRadiusMeters)m, Outer: \(outerRadiusMeters)m")
    }
    
    /**
     * Calculate radius in meters from screen pixels
     */
    private func calculateRadiusInMeters(from center: CLLocationCoordinate2D, radiusPx: CGFloat, projection: GMSProjection) -> CLLocationDistance {
        let centerPoint = projection.point(for: center)
        let edgePoint = CGPoint(x: centerPoint.x + radiusPx, y: centerPoint.y)
        let edgeCoordinate = projection.coordinate(for: edgePoint)
        
        let location1 = CLLocation(latitude: center.latitude, longitude: center.longitude)
        let location2 = CLLocation(latitude: edgeCoordinate.latitude, longitude: edgeCoordinate.longitude)
        
        return location1.distance(from: location2)
    }
    
    /**
     * Animate vehicle marker along its latestPositions path
     */
    private func animateVehicleMovement(vehicleId: String, positions: [CLLocationCoordinate2D]) {
        guard positions.count >= 2 else { return }
        
        // Don't animate if we're in cluster mode
        guard currentZoomTier != .clusters else {
            print("🚫 ClusterManager: Blocking animation for \(vehicleId) - in cluster mode")
            return
        }
        
        guard let marker = markersById[vehicleId] else { return }
        guard marker.map != nil else { return } // Don't animate invisible markers
        guard isMarkerInVisibleRings(marker) else { return } // Don't animate off-screen markers
        
        // Check if we've reached max concurrent animations
        guard animatingVehicles.count < maxConcurrentAnimations else {
            print("iOS: Max concurrent animations reached, skipping animation for \(vehicleId)")
            return
        }
        
        animatingVehicles.insert(vehicleId)
        
        // Animate through each position
        DispatchQueue.global(qos: .userInteractive).async { [weak self] in
            for i in 1..<positions.count {
                let startPos = positions[i - 1]
                let endPos = positions[i]
                
                // Calculate animation duration based on distance (min 200ms, max 1000ms)
                let startLocation = CLLocation(latitude: startPos.latitude, longitude: startPos.longitude)
                let endLocation = CLLocation(latitude: endPos.latitude, longitude: endPos.longitude)
                let distance = startLocation.distance(from: endLocation)
                let duration = max(0.2, min(1.0, distance / 10)) // 200ms to 1000ms
                
                let startTime = CACurrentMediaTime()
                let endTime = startTime + duration
                
                while CACurrentMediaTime() < endTime {
                    let progress = Float((CACurrentMediaTime() - startTime) / duration)
                    let interpolatedLat = startPos.latitude + (endPos.latitude - startPos.latitude) * Double(progress)
                    let interpolatedLng = startPos.longitude + (endPos.longitude - startPos.longitude) * Double(progress)
                    
                    DispatchQueue.main.async {
                        marker.position = CLLocationCoordinate2D(latitude: interpolatedLat, longitude: interpolatedLng)
                    }
                    
                    // Check if marker is still visible and in rings
                    if marker.map == nil || !(self?.isMarkerInVisibleRings(marker) ?? false) {
                        break
                    }
                    
                    Thread.sleep(forTimeInterval: 1.0/60.0) // ~60fps
                }
                
                // Ensure final position is set
                DispatchQueue.main.async {
                    marker.position = endPos
                }
            }
            
            DispatchQueue.main.async {
                self?.animatingVehicles.remove(vehicleId)
                print("iOS: Animation completed for vehicle: \(vehicleId)")
            }
        }
    }
    
    /**
     * Process live tracking animations for vehicles with updated latestPositions
     */
    private func processLiveTrackingAnimations(_ vehicles: [[String: Any]]) {
        // Don't process animations if we're in cluster mode
        if currentZoomTier == .clusters {
            print("🚫 ClusterManager: Skipping live tracking animations - in cluster mode")
            return
        }
        
        var vehiclesWithNewPositions: [[String: Any]] = []
        var vehiclesInRings: [[String: Any]] = []
        
        // Check which vehicles have new latestPositions and are in visible rings
        for vehicle in vehicles {
            guard let vehicleId = vehicle["id"] as? String,
                  let latestPositions = vehicle["latestPositions"] as? String else { continue }
            
            let currentPositions = parseLatestPositions(latestPositions)
            let previousPositions = vehiclePositions[vehicleId] ?? []
            
            // Check if positions have changed
            let hasNewPositions = !areCoordinateArraysEqual(currentPositions, previousPositions) && !currentPositions.isEmpty
            
            if hasNewPositions {
                vehiclePositions[vehicleId] = currentPositions
                vehiclesWithNewPositions.append(vehicle)
                
                // Check if vehicle is in visible rings
                if let marker = markersById[vehicleId], isMarkerInVisibleRings(marker) {
                    vehiclesInRings.append(vehicle)
                }
            }
        }
        
        print("iOS Live tracking: \(vehiclesWithNewPositions.count) vehicles with new positions, \(vehiclesInRings.count) in visible rings")
        
        // Smart animation selection: prioritize vehicles with new positions in rings
        var vehiclesToAnimate: [[String: Any]] = []
        
        // First, add vehicles with new positions that are in rings
        vehiclesToAnimate.append(contentsOf: vehiclesInRings)
        
        // If we have slots left, add random vehicles from the remaining pool
        let remainingVehicles = vehicles.filter { vehicle in
            guard let vehicleId = vehicle["id"] as? String else { return false }
            return !vehiclesToAnimate.contains { $0["id"] as? String == vehicleId } &&
                   !animatingVehicles.contains(vehicleId) &&
                   markersById[vehicleId] != nil &&
                   isMarkerInVisibleRings(markersById[vehicleId]!)
        }
        
        if !remainingVehicles.isEmpty && vehiclesToAnimate.count < maxConcurrentAnimations {
            let randomVehicles = Array(remainingVehicles.shuffled().prefix(maxConcurrentAnimations - vehiclesToAnimate.count))
            vehiclesToAnimate.append(contentsOf: randomVehicles)
        }
        
        // Start animations for selected vehicles
        for vehicle in vehiclesToAnimate {
            guard let vehicleId = vehicle["id"] as? String,
                  let positions = vehiclePositions[vehicleId],
                  positions.count >= 2 else { continue }
            
            animateVehicleMovement(vehicleId: vehicleId, positions: positions)
            print("iOS: Starting live tracking animation for vehicle: \(vehicle["name"] ?? vehicleId)")
        }
    }
    
    /**
     * Trigger live tracking animations when data changes
     */
    func triggerLiveTrackingAnimations(_ vehicles: [[String: Any]]) {
        // Only process animations if not in cluster mode
        if currentZoomTier != .clusters {
            processLiveTrackingAnimations(vehicles)
        } else {
            print("🚫 ClusterManager: Skipping triggerLiveTrackingAnimations - in cluster mode")
        }
    }
    
    /**
     * Handle zoom level changes - stop animations when in cluster mode
     */
    func onZoomChanged(_ newZoom: Float) {
        let zoomTier = getZoomTier(zoom: newZoom)
        currentZoomTier = zoomTier
        
        print("🗺️ ClusterManager: Zoom changed to \(newZoom) - Tier: \(zoomTier)")
        
        // Stop all animations if we're in cluster mode
        if zoomTier == .clusters {
            stopAllAnimations()
            print("🛑 ClusterManager: Stopping all animations - clusters visible at zoom \(newZoom)")
        }
    }
    
    /**
     * Determine zoom tier based on zoom level
     */
    private func getZoomTier(zoom: Float) -> ZoomTier {
        if zoom <= CLOSE_VIEW_MAX {
            return .clusters  // Clustering at FAR_VIEW, MEDIUM_VIEW, and CLOSE_VIEW (0-14)
        } else {
            return .individual  // Individual vehicles from DETAILED_VIEW onwards (14+)
        }
    }
    
    /**
     * Stop all vehicle animations
     */
    private func stopAllAnimations() {
        print("🛑 ClusterManager: Stopping all animations for \(animatingVehicles.count) vehicles")
        
        // Clear all animating vehicles
        animatingVehicles.removeAll()
        
        print("✅ ClusterManager: All animations stopped")
    }
    
    func cleanup() {
        clusterManager.clearItems()
        vehicleItems.removeAll()
        markersById.removeAll()
        
        // Clean up ring visualization
        innerRingCircle?.map = nil
        outerRingCircle?.map = nil
        innerRingCircle = nil
        outerRingCircle = nil
        
        // Clean up live tracking data
        vehiclePositions.removeAll()
        animatingVehicles.removeAll()
        
        print("iOS ClusterManager cleaned up")
    }
    
    
    /**
     * Load car marker icon from URL or local asset
     * Delegates all icon loading to VehicleIconCache (handles URL + local assets + caching)
     * @param vehicle Vehicle dictionary containing icon URL and status
     * @param isLarge Unused parameter (kept for API compatibility - all icons are 22x34pt)
     * @param completion Completion handler with loaded icon
     */
    func loadCarMarkerIcon(
        for vehicle: [String: Any],
        isLarge: Bool = false,
        completion: @escaping (UIImage?) -> Void
    ) {
        let status = vehicle["status"] as? String ?? "ACTIVE"
        let iconURL = vehicle["icon"] as? String
        // Fixed size: 22pt width x 34pt height (matches Android 22dp x 34dp)
        let targetWidth: CGFloat = 22.0
        let targetHeight: CGFloat = 34.0

        // Delegate all icon loading to VehicleIconCache
        VehicleIconCache.shared.loadIcon(
            iconURL: iconURL,
            status: status,
            targetWidth: targetWidth,
            targetHeight: targetHeight,
            completion: completion
        )
    }

    // Add marker pooling for iOS
    private func getMarkerFromPool() -> GMSMarker {
        if let marker = markerPool.popLast() {
            return marker
        }
        return GMSMarker()
    }

    private func returnMarkerToPool(_ marker: GMSMarker) {
        if markerPool.count < maxPoolSize {
            marker.map = nil
            markerPool.append(marker)
        } else {
            marker.map = nil
        }
    }

    // Helper method to calculate distance between two coordinates
    private func calculateDistance(from: CLLocationCoordinate2D, to: CLLocationCoordinate2D) -> CLLocationDistance {
        let fromLocation = CLLocation(latitude: from.latitude, longitude: from.longitude)
        let toLocation = CLLocation(latitude: to.latitude, longitude: to.longitude)
        return fromLocation.distance(from: toLocation)
    }
    
    // Helper method to compare two coordinate arrays
    private func areCoordinateArraysEqual(_ array1: [CLLocationCoordinate2D], _ array2: [CLLocationCoordinate2D]) -> Bool {
        guard array1.count == array2.count else { return false }
        
        for (coord1, coord2) in zip(array1, array2) {
            if abs(coord1.latitude - coord2.latitude) > 1e-7 || abs(coord1.longitude - coord2.longitude) > 1e-7 {
                return false
            }
        }
        
        return true
    }
}

// MARK: - GMUClusterManagerDelegate
extension ClusterManager: GMUClusterManagerDelegate {
    func clusterManager(_ clusterManager: GMUClusterManager, didTap cluster: GMUCluster) -> Bool {
        print("iOS ClusterManager: Cluster tapped with \(cluster.count) items")
        
        // Build bounds that contain every marker in the cluster so the camera reveals them in one gesture
        var bounds = GMSCoordinateBounds()
        for item in cluster.items {
            bounds = bounds.includingCoordinate(item.position)
        }

        // Choose padding based on cluster size (larger clusters need a bit more space to avoid edge clipping)
        let padding: CGFloat
        switch cluster.count {
        case 0...10: padding = 80
        case 11...25: padding = 110
        default: padding = 140
        }

        // Fit the camera to the cluster bounds with a short animation
        CATransaction.begin()
        CATransaction.setAnimationDuration(0.35)
        mapView.animate(with: GMSCameraUpdate.fit(bounds, withPadding: padding))
        CATransaction.commit()

        // Ensure we cross the clustering threshold (zoom > 14) so markers split on the very first tap
        let minimumZoomForSingleMarkers: Float = 15.2
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.36) { [weak self] in
            guard let self = self else { return }
            let currentZoom = self.mapView.camera.zoom
            guard currentZoom < minimumZoomForSingleMarkers else { return }
            let targetZoom = min(self.mapView.maxZoom, minimumZoomForSingleMarkers)
            self.mapView.animate(toZoom: targetZoom)
        }

        return true
    }
    
    func clusterManager(_ clusterManager: GMUClusterManager, didTap clusterItem: GMUClusterItem) -> Bool {
        // Handle individual marker taps
        if let vehicleItem = clusterItem as? VehicleClusterItem {
            let vehicleId = vehicleItem.vehicleId
            print("iOS ClusterManager: Marker tapped for vehicle \(vehicleId)")
            
            // Isolate the marker automatically
            isolateMarker(vehicleId)
            
            // Find the vehicle data and dispatch event with proper structure
            if let vehicle = vehicles.first(where: { ($0["id"] as? String) == vehicleId }) {
                // Pass the vehicle data to the view's handler
                onVehiclePress?(["vehicle": vehicle])
            }
            
            return true
        }
        return false
    }
    
    /**
     * Isolate a single marker by hiding all others
     */
    func isolateMarker(_ vehicleId: String) {
        print("🎯 iOS: Isolating marker for vehicle: \(vehicleId)")
        
        // Set selected vehicle in enhanced movement manager
        enhancedMovementManager.setSelectedVehicle(vehicleId: vehicleId)
        selectedVehicleId = vehicleId
        isShowingOnlySelected = true
        clusterRenderer.selectedVehicleId = vehicleId
        setMarkerVisibility(selectedVehicleId: vehicleId, showOnlySelected: true)
        
        print("🎯 iOS: Isolated marker: \(vehicleId)")
    }
    
    /**
     * Restore all markers after isolation
     */
    func restoreMarkers() {
        print("🔄 iOS: Restoring all markers")
        
        // Clear selected vehicle in enhanced movement manager
        enhancedMovementManager.setSelectedVehicle(vehicleId: nil)
        selectedVehicleId = nil
        isShowingOnlySelected = false
        
        // Animate camera to DETAILED zoom level (closed view)
        animateCameraToDetailedView()
        
        clusterRenderer.selectedVehicleId = nil
        setMarkerVisibility(selectedVehicleId: "", showOnlySelected: false)
        
        print("🔄 iOS: Restored \(markersById.count) markers")
    }
    
    /**
     * Animate camera to DETAILED zoom level (closed view) when vehicle is deselected
     */
    private func animateCameraToDetailedView() {
        let currentCameraPosition = mapView.camera
        let detailedZoom = MEDIUM_VIEW_MAX + 2.0 // 13.0f for good individual vehicle view
        
        if currentCameraPosition.zoom < detailedZoom {
            let cameraUpdate = GMSCameraUpdate.setCamera(
                GMSCameraPosition(
                    target: currentCameraPosition.target,
                    zoom: detailedZoom,
                    bearing: currentCameraPosition.bearing,
                    viewingAngle: currentCameraPosition.viewingAngle
                )
            )
            
            mapView.animate(with: cameraUpdate)
            
            // Update enhanced movement manager after animation
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                self?.enhancedMovementManager.onZoomChanged(newZoom: detailedZoom)
                print("🎥 iOS: Camera animated to detailed view (zoom: \(detailedZoom))")
            }
        }
    }
    
}

// MARK: - GMSMapViewDelegate
extension ClusterManager: GMSMapViewDelegate {
    func mapView(_ mapView: GMSMapView, didTap marker: GMSMarker) -> Bool {
        // Handle individual marker taps
        if let userData = marker.userData as? String {
            print("iOS ClusterManager: Marker tapped for vehicle \(userData)")
            
            // Isolate the marker automatically
            isolateMarker(userData)
            
            // Find the vehicle data and dispatch event
            if let vehicle = vehicles.first(where: { ($0["id"] as? String) == userData }) {
                onVehiclePress?(["vehicle": vehicle])
            }
            
            return true
        }
        return false
    }
}
