import Foundation
import GoogleMaps
import UIKit

/**
 * Enhanced Movement Manager - Native iOS Implementation
 * Handles smooth vehicle movement with heading animation, smart trail management
 * and continuous updates even for selected vehicles
 */
class EnhancedMovementManager {
    private let mapView: GMSMapView
    private let smartTrailManager: SmartTrailManager
    
    // MARK: - Constants
    private static let MAX_CONCURRENT_ANIMATIONS = 8
    private static let HEADING_ANIMATION_DURATION: TimeInterval = 0.8 // 800ms for smooth heading turn
    private static let MOVEMENT_ANIMATION_DURATION: TimeInterval = 4.0 // 4 seconds for position movement
    private static let CLUSTER_ZOOM_MAX: Float = 11.0
    private static let INDIVIDUAL_ZOOM_MIN: Float = 11.0
    private static let DETAILED_ZOOM_MIN: Float = 14.0
    
    // MARK: - Data Structures
    enum ZoomTier {
        case clusters, individual, detailed
    }
    
    class AnimationState {
        let vehicleId: String
        var isAnimating: Bool = false
        var currentPosition: CLLocationCoordinate2D
        var targetPosition: CLLocationCoordinate2D
        var currentHeading: Float = 0
        var targetHeading: Float = 0
        var headingAnimationProgress: Float = 0
        var movementAnimationProgress: Float = 0
        var predictedPath: [CLLocationCoordinate2D] = []
        var lastUpdateTime: TimeInterval = Date().timeIntervalSince1970
        
        init(vehicleId: String, currentPosition: CLLocationCoordinate2D, targetPosition: CLLocationCoordinate2D, currentHeading: Float, targetHeading: Float) {
            self.vehicleId = vehicleId
            self.currentPosition = currentPosition
            self.targetPosition = targetPosition
            self.currentHeading = currentHeading
            self.targetHeading = targetHeading
        }
    }
    
    // MARK: - Properties
    private var activeAnimations: [String: AnimationState] = [:]
    private var vehicleMarkers: [String: GMSMarker] = [:]
    private var vehicleStatuses: [String: String] = [:] // Track vehicle statuses
    private var headingAnimators: [String: Any] = [:] // CADisplayLink or Timer
    private var movementAnimators: [String: Any] = [:] // CADisplayLink or Timer
    private var currentZoomTier: ZoomTier = .clusters
    private var selectedVehicleId: String?
    private weak var clusterManager: ClusterManager? // Reference to cluster manager for icon updates
    
    // MARK: - Initialization
    init(mapView: GMSMapView, smartTrailManager: SmartTrailManager, clusterManager: ClusterManager? = nil) {
        self.mapView = mapView
        self.smartTrailManager = smartTrailManager
        self.clusterManager = clusterManager
        print("🚗 EnhancedMovementManager initialized")
    }
    
    // MARK: - Public Methods
    
    /**
     * Register a vehicle marker for movement management
     */
    func registerVehicle(vehicle: [String: Any], marker: GMSMarker) {
        guard let vehicleId = vehicle["id"] as? String,
              let lat = vehicle["latitude"] as? Double,
              let lng = vehicle["longitude"] as? Double else { return }
        
        vehicleMarkers[vehicleId] = marker
        vehicleStatuses[vehicleId] = vehicle["status"] as? String ?? "ACTIVE" // Track initial status
        
        let currentPos = CLLocationCoordinate2D(latitude: lat, longitude: lng)
        let heading = vehicle["heading"] as? Float ?? 0
        
        activeAnimations[vehicleId] = AnimationState(
            vehicleId: vehicleId,
            currentPosition: currentPos,
            targetPosition: currentPos,
            currentHeading: heading,
            targetHeading: heading
        )
        
        print("🚗 Registered vehicle \(vehicleId) for enhanced movement with status \(vehicleStatuses[vehicleId] ?? "UNKNOWN")")
    }
    
    /**
     * Update vehicle data and handle movement animation
     * This works for ALL vehicles including selected ones
     */
    func updateVehicle(vehicle: [String: Any], forceUpdate: Bool = false) {
        guard let vehicleId = vehicle["id"] as? String,
              let marker = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else { return }
        
        // Check for status change and update marker icon if needed
        let currentStatus = vehicle["status"] as? String ?? "ACTIVE"
        let previousStatus = vehicleStatuses[vehicleId]
        if previousStatus != currentStatus {
            vehicleStatuses[vehicleId] = currentStatus
            updateMarkerIcon(vehicle: vehicle, marker: marker)
            print("🎨 Status changed for \(vehicleId): \(previousStatus ?? "UNKNOWN") → \(currentStatus)")
        }
        
        // Parse trail coordinates
        let newTrailCoords = parseTrailCoordinates(from: vehicle)
        guard !newTrailCoords.isEmpty else { return }
        
        // Add to smart trail manager
        let vehicleSpeed = vehicle["speed"] as? Float ?? 0
        let vehicleHeading = vehicle["heading"] as? Float ?? 0
        
        let trailResult = smartTrailManager.addTrailData(
            vehicleId: vehicleId,
            newTrail: newTrailCoords,
            vehicleSpeed: vehicleSpeed,
            vehicleHeading: vehicleHeading
        )
        
        // Update trail polyline if vehicle is selected
        if vehicleId == selectedVehicleId {
            // If there's no existing polyline, draw one; otherwise update it
            if let trailData = smartTrailManager.getTrailData(vehicleId: vehicleId), !trailData.rounds.isEmpty {
                smartTrailManager.drawTrailPolyline(vehicleId: vehicleId, isSelected: true)
            }
        }
        
        // Only animate if there's significant movement or forced update
        guard trailResult.hasNewData || forceUpdate else {
            print("🚗 No significant movement for \(vehicleId), skipping animation")
            return
        }
        
        // Check if vehicle should be animated based on zoom tier
        guard shouldAnimateVehicle() else {
            print("🚗 Zoom tier doesn't allow animation for \(vehicleId)")
            return
        }
        
        // QUICK FIX: Reverse trail order since animation is working backwards
        let reversedTrail = Array(newTrailCoords.reversed())
        guard let newTargetPosition = reversedTrail.last else {
            print("🚗 No target position available for \(vehicleId)")
            return
        }
        let newTargetHeading = vehicleHeading
        
        // Check if vehicle status allows animation (only ACTIVE vehicles should animate)
        guard shouldAnimateBasedOnStatus(currentStatus) else {
            print("🚗 Vehicle status \(currentStatus) doesn't allow animation for \(vehicleId)")
            // Still update the marker position to the latest coordinates without animation
            updateMarkerPositionWithoutAnimation(vehicle: vehicle, newPosition: newTargetPosition)
            return
        }
        
        // Use trail coordinates as the movement path if we have multiple points
        let actualTrailPath = reversedTrail.count > 1 ? 
            Array(reversedTrail.dropFirst()) : // Skip the first point (current position)
            trailResult.predictedPath
        
        // Start smooth movement with heading animation first
        startEnhancedMovement(
            vehicleId: vehicleId,
            targetPosition: newTargetPosition,
            targetHeading: newTargetHeading,
            predictedPath: actualTrailPath,
            movementSignificance: trailResult.movementSignificance
        )
        
        print("🚗 Updated vehicle \(vehicleId) - Significance: \(trailResult.movementSignificance)")
    }
    
    /**
     * Handle zoom level changes
     */
    func onZoomChanged(newZoom: Float) {
        currentZoomTier = {
            switch newZoom {
            case ..<Self.INDIVIDUAL_ZOOM_MIN: return .clusters
            case ..<Self.DETAILED_ZOOM_MIN: return .individual
            default: return .detailed
            }
        }()
        
        print("🚗 Zoom changed to \(newZoom) - Tier: \(currentZoomTier)")
        
        if currentZoomTier == .clusters {
            stopAllAnimations()
        }
    }
    
    /**
     * Set selected vehicle (this vehicle will always receive updates)
     */
    func setSelectedVehicle(vehicleId: String?) {
        let previousSelectedVehicleId = selectedVehicleId
        
        // Hide polyline for previously selected vehicle (keep trail data for movement)
        if let previousId = previousSelectedVehicleId, previousId != vehicleId {
            smartTrailManager.drawTrailPolyline(vehicleId: previousId, isSelected: false)
            print("🚗 Hidden polyline for previously selected vehicle: \(previousId) (keeping trail data for movement)")
        }
        
        selectedVehicleId = vehicleId
        
        if let vehicleId = vehicleId {
            // Draw polyline for newly selected vehicle (if it has trail data)
            smartTrailManager.drawTrailPolyline(vehicleId: vehicleId, isSelected: true)
            
            // Force an update for this vehicle to ensure trail data is added and polyline is drawn
            if vehicleMarkers[vehicleId] != nil && activeAnimations[vehicleId] != nil {
                print("🔄 Forcing trail data update for newly selected vehicle: \(vehicleId)")
                // We'll trigger an update on the next vehicle data cycle
            }
            
            print("✅ Selected vehicle: \(vehicleId) - will draw trail polyline and continue receiving movement updates")
        } else {
            // Clear all trail polylines when no vehicle is selected
            smartTrailManager.clearAllTrails()
            print("❌ No vehicle selected - cleared all trail polylines")
        }
    }
    
    /**
     * Stop animation for specific vehicle
     */
    func stopVehicleAnimation(vehicleId: String) {
        // Stop heading animation
        if let headingTimer = headingAnimators[vehicleId] as? Timer {
            headingTimer.invalidate()
        } else if let headingDisplayLink = headingAnimators[vehicleId] as? CADisplayLink {
            headingDisplayLink.invalidate()
        }
        headingAnimators.removeValue(forKey: vehicleId)
        
        // Stop movement animation
        if let movementTimer = movementAnimators[vehicleId] as? Timer {
            movementTimer.invalidate()
        } else if let movementDisplayLink = movementAnimators[vehicleId] as? CADisplayLink {
            movementDisplayLink.invalidate()
        }
        movementAnimators.removeValue(forKey: vehicleId)
        
        activeAnimations[vehicleId]?.isAnimating = false
    }
    
    /**
     * Stop all animations
     */
    func stopAllAnimations() {
        for (vehicleId, _) in headingAnimators {
            stopVehicleAnimation(vehicleId: vehicleId)
        }
        for (vehicleId, _) in movementAnimators {
            stopVehicleAnimation(vehicleId: vehicleId)
        }
        
        for (_, animationState) in activeAnimations {
            animationState.isAnimating = false
        }
        
        print("🚗 Stopped all movement animations")
    }
    
    /**
     * Unregister vehicle
     */
    func unregisterVehicle(vehicleId: String) {
        stopVehicleAnimation(vehicleId: vehicleId)
        vehicleMarkers.removeValue(forKey: vehicleId)
        activeAnimations.removeValue(forKey: vehicleId)
        smartTrailManager.clearVehicleTrail(vehicleId: vehicleId)
        
        print("🚗 Unregistered vehicle \(vehicleId)")
    }
    
    /**
     * Get animation state for a vehicle
     */
    func getAnimationState(vehicleId: String) -> AnimationState? {
        return activeAnimations[vehicleId]
    }
    
    /**
     * Get active animations count
     */
    func getActiveAnimationsCount() -> Int {
        return activeAnimations.values.filter { $0.isAnimating }.count
    }
    
    /**
     * Update marker icon based on vehicle status and zoom level
     */
    private func updateMarkerIcon(vehicle: [String: Any], marker: GMSMarker) {
        let status = vehicle["status"] as? String ?? "ACTIVE"
        let heading = vehicle["heading"] as? Double ?? 0.0
        let iconURL = vehicle["icon"] as? String

        // Fixed size: 22pt width x 34pt height (optimized for mobile)
        let targetWidth: CGFloat = 22.0
        let targetHeight: CGFloat = 34.0

        // Set placeholder immediately, then load URL icon
        if let placeholderIcon = VehicleIconCache.shared.loadLocalAsset(
            for: status,
            targetWidth: targetWidth,
            targetHeight: targetHeight
        ) {
            marker.icon = placeholderIcon
        }

        VehicleIconCache.shared.loadIcon(
            iconURL: iconURL,
            status: status,
            targetWidth: targetWidth,
            targetHeight: targetHeight
        ) { [weak marker] icon in
            guard let marker = marker, let icon = icon else { return }
            marker.icon = icon
        }

        marker.rotation = heading
    }
    
    /**
     * Cleanup resources
     */
    func cleanup() {
        stopAllAnimations()
        vehicleMarkers.removeAll()
        vehicleStatuses.removeAll()
        activeAnimations.removeAll()
        smartTrailManager.cleanup()
        
        print("🚗 Enhanced movement manager cleaned up")
    }
    
    /**
     * Perform periodic maintenance on trail data to prevent memory accumulation
     * Call this periodically (e.g., every 60 seconds) to manage memory usage
     */
    func performTrailMaintenance() {
        // Trim trail history for all vehicles to keep only recent entries
        smartTrailManager.trimAllVehicleTrails()
        
        // Clear stale trails for vehicles that haven't moved in 5 minutes
        smartTrailManager.clearStaleTrails(olderThanSeconds: 300)
        
        print("🧽 Performed trail maintenance - memory optimized")
    }
    
    // MARK: - Private Methods
    
    /**
     * Start enhanced movement with heading animation first, then position movement
     */
    private func startEnhancedMovement(vehicleId: String,
                                     targetPosition: CLLocationCoordinate2D,
                                     targetHeading: Float,
                                     predictedPath: [CLLocationCoordinate2D],
                                     movementSignificance: SmartTrailManager.MovementSignificance) {
        guard let marker = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else { return }
        
        // Don't start if we're at max concurrent animations (except for selected vehicle)
        let currentlyAnimating = activeAnimations.values.filter { $0.isAnimating }.count
        if currentlyAnimating >= Self.MAX_CONCURRENT_ANIMATIONS && vehicleId != selectedVehicleId {
            print("🚗 Max concurrent animations reached, skipping \(vehicleId)")
            return
        }
        
        // Stop any existing animations for this vehicle
        stopVehicleAnimation(vehicleId: vehicleId)
        
        // CRITICAL FIX: Sync animation state with actual marker position before starting new animation
        // This prevents backward animation by ensuring we start from the correct current position
        animationState.currentPosition = marker.position
        animationState.currentHeading = Float(marker.rotation)
        
        // Update animation state
        animationState.targetPosition = targetPosition
        animationState.targetHeading = targetHeading
        animationState.predictedPath = predictedPath
        animationState.isAnimating = true
        animationState.lastUpdateTime = Date().timeIntervalSince1970
        
        print("🎯 Animation sync for \(vehicleId): Current=\(marker.position), Target=\(targetPosition)")
        
        // Calculate heading difference for smooth rotation
        let headingDifference = calculateShortestRotation(from: animationState.currentHeading, to: targetHeading)
        
        // Step 1: Animate heading change first
        if abs(headingDifference) > 5 { // Only animate if significant heading change
            animateHeadingChange(vehicleId: vehicleId, headingDifference: headingDifference) {
                // Step 2: Start position movement after heading is complete
                self.animatePositionMovement(vehicleId: vehicleId, movementSignificance: movementSignificance)
            }
        } else {
            // No significant heading change, start position movement immediately
            animatePositionMovement(vehicleId: vehicleId, movementSignificance: movementSignificance)
        }
    }
    
    /**
     * Animate heading change first (Uber-style)
     */
    private func animateHeadingChange(vehicleId: String, headingDifference: Float, onComplete: @escaping () -> Void) {
        guard let _ = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else { return }
        
        let startTime = CACurrentMediaTime()
        let startHeading = animationState.currentHeading
        
        let displayLink = CADisplayLink(target: self, selector: #selector(updateHeadingAnimation(_:)))
        displayLink.preferredFramesPerSecond = 60
        
        // Store animation data
        let animationData = [
            "vehicleId": vehicleId,
            "startTime": startTime,
            "startHeading": startHeading,
            "headingDifference": headingDifference,
            "onComplete": onComplete
        ] as [String : Any]
        
        // Use a unique key to store animation data
        objc_setAssociatedObject(displayLink, "animationData", animationData, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        
        headingAnimators[vehicleId] = displayLink
        displayLink.add(to: .main, forMode: .common)
        
        print("🚗 Started heading animation for \(vehicleId): \(headingDifference)°")
    }
    
    @objc private func updateHeadingAnimation(_ displayLink: CADisplayLink) {
        guard let animationData = objc_getAssociatedObject(displayLink, "animationData") as? [String: Any],
              let vehicleId = animationData["vehicleId"] as? String,
              let startTime = animationData["startTime"] as? TimeInterval,
              let startHeading = animationData["startHeading"] as? Float,
              let headingDifference = animationData["headingDifference"] as? Float,
              let onComplete = animationData["onComplete"] as? () -> Void,
              let marker = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else {
            displayLink.invalidate()
            return
        }
        
        let currentTime = CACurrentMediaTime()
        let progress = Float((currentTime - startTime) / Self.HEADING_ANIMATION_DURATION)
        
        if progress >= 1.0 {
            // Animation complete
            animationState.currentHeading = normalizeHeading(startHeading + headingDifference)
            marker.rotation = CLLocationDegrees(animationState.currentHeading)
            
            displayLink.invalidate()
            headingAnimators.removeValue(forKey: vehicleId)
            onComplete()
        } else {
            // Update heading with easing
            let easedProgress = easeInOutCubic(progress)
            let currentHeading = startHeading + (headingDifference * easedProgress)
            
            animationState.currentHeading = normalizeHeading(currentHeading)
            animationState.headingAnimationProgress = progress
            marker.rotation = CLLocationDegrees(animationState.currentHeading)
        }
    }
    
    /**
     * Animate position movement (after heading is aligned)
     */
    private func animatePositionMovement(vehicleId: String, movementSignificance: SmartTrailManager.MovementSignificance) {
        guard let marker = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else { return }
        
        let startPosition = animationState.currentPosition
        let targetPosition = animationState.targetPosition
        let predictedPath = animationState.predictedPath
        
        // Create movement path - prioritize trail data for realistic movement
        let movementPath: [CLLocationCoordinate2D]
        if !predictedPath.isEmpty {
            // Use predicted path but ensure it starts from current position and ends at target
            movementPath = [startPosition] + Array(predictedPath.prefix(6)) + [targetPosition]
        } else {
            // Create a smooth direct path from current position to target
            // This ensures movement is always in the forward direction based on heading
            movementPath = createSmoothPath(from: startPosition, to: targetPosition)
        }
        
        // Validate path direction - ensure we're moving in the intended direction
        if movementPath.count >= 2, let firstPoint = movementPath.first, let lastPoint = movementPath.last {
            let pathDirection = calculateBearing(from: firstPoint, to: lastPoint)
            let headingDifference = abs(calculateShortestRotation(from: pathDirection, to: animationState.targetHeading))
            
            // If path direction differs significantly from intended heading, log warning
            if headingDifference > 90 {
                print("⚠️ Path direction (\(pathDirection)°) differs from heading (\(animationState.targetHeading)°) by \(headingDifference)° for \(vehicleId)")
            }
        }
        
        // Adjust animation duration based on movement significance
        let duration: TimeInterval = {
            switch movementSignificance {
            case .high: return Self.MOVEMENT_ANIMATION_DURATION
            case .medium: return Self.MOVEMENT_ANIMATION_DURATION + 1.0
            case .low: return Self.MOVEMENT_ANIMATION_DURATION + 2.0
            default: return Self.MOVEMENT_ANIMATION_DURATION
            }
        }()
        
        let startTime = CACurrentMediaTime()
        
        let displayLink = CADisplayLink(target: self, selector: #selector(updateMovementAnimation(_:)))
        displayLink.preferredFramesPerSecond = 60
        
        // Store animation data
        let animationData = [
            "vehicleId": vehicleId,
            "startTime": startTime,
            "duration": duration,
            "movementPath": movementPath
        ] as [String : Any]
        
        objc_setAssociatedObject(displayLink, "animationData", animationData, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        
        movementAnimators[vehicleId] = displayLink
        displayLink.add(to: .main, forMode: .common)
        
        print("🚗 Started position animation for \(vehicleId) with \(movementPath.count) waypoints")
    }
    
    @objc private func updateMovementAnimation(_ displayLink: CADisplayLink) {
        guard let animationData = objc_getAssociatedObject(displayLink, "animationData") as? [String: Any],
              let vehicleId = animationData["vehicleId"] as? String,
              let startTime = animationData["startTime"] as? TimeInterval,
              let duration = animationData["duration"] as? TimeInterval,
              let movementPath = animationData["movementPath"] as? [CLLocationCoordinate2D],
              let marker = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else {
            displayLink.invalidate()
            return
        }
        
        let currentTime = CACurrentMediaTime()
        let progress = Float((currentTime - startTime) / duration)
        
        if progress >= 1.0 {
            // Animation complete
            animationState.currentPosition = animationState.targetPosition
            animationState.isAnimating = false
            marker.position = animationState.targetPosition
            
            displayLink.invalidate()
            movementAnimators.removeValue(forKey: vehicleId)
            
            print("🚗 Completed movement animation for \(vehicleId)")
        } else {
            // Update position along path
            let currentPos = interpolateAlongPath(path: movementPath, progress: progress)
            animationState.currentPosition = currentPos
            animationState.movementAnimationProgress = progress
            marker.position = currentPos
        }
    }
    
    // MARK: - Helper Functions
    
    private func shouldAnimateVehicle() -> Bool {
        return currentZoomTier != .clusters
    }
    
    private func parseTrailCoordinates(from vehicle: [String: Any]) -> [CLLocationCoordinate2D] {
        // First try the new trail format (array of coordinates)
        if let trail = vehicle["trail"] as? [[String: Any]] {
            let coordinates = trail.compactMap { coord -> CLLocationCoordinate2D? in
                guard let lat = coord["latitude"] as? Double,
                      let lng = coord["longitude"] as? Double else { return nil }
                return CLLocationCoordinate2D(latitude: lat, longitude: lng)
            }
            return Array(coordinates.prefix(8)) // Maximum 8 points for performance
        }
        
        // Fallback to old latestPositions format (string) for backward compatibility
        if let positions = vehicle["latestPositions"] as? String {
            return parseLatestPositions(from: positions)
        }
        
        // Fallback to current position if no trail data
        if let lat = vehicle["latitude"] as? Double,
           let lng = vehicle["longitude"] as? Double {
            return [CLLocationCoordinate2D(latitude: lat, longitude: lng)]
        }
        
        return []
    }
    
    private func parseLatestPositions(from positions: String) -> [CLLocationCoordinate2D] {
        let coordinates = positions.components(separatedBy: ";")
            .compactMap { coord -> CLLocationCoordinate2D? in
                let parts = coord.components(separatedBy: "/")
                guard parts.count == 2,
                      let lat = Double(parts[0]),
                      let lng = Double(parts[1]) else { return nil }
                return CLLocationCoordinate2D(latitude: lat, longitude: lng)
            }
            .prefix(8) // Maximum 8 points for performance
        
        return Array(coordinates)
    }
    
    private func calculateShortestRotation(from: Float, to: Float) -> Float {
        var diff = to - from
        while diff > 180 { diff -= 360 }
        while diff < -180 { diff += 360 }
        return diff
    }
    
    /**
     * Calculate bearing between two points in degrees (0° = North)
     */
    private func calculateBearing(from start: CLLocationCoordinate2D, to end: CLLocationCoordinate2D) -> Float {
        let deltaLat = end.latitude - start.latitude
        let deltaLng = end.longitude - start.longitude
        
        // Calculate bearing using atan2
        var bearing = atan2(deltaLng, deltaLat) * (180.0 / Double.pi)
        
        // Convert from mathematical angle to compass bearing (0° = North)
        bearing = (90 - bearing + 360).truncatingRemainder(dividingBy: 360)
        
        return Float(bearing)
    }
    
    private func normalizeHeading(_ heading: Float) -> Float {
        var normalized = heading.truncatingRemainder(dividingBy: 360)
        if normalized < 0 { normalized += 360 }
        return normalized
    }
    
    private func easeInOutCubic(_ t: Float) -> Float {
        return t < 0.5 ? 4 * t * t * t : 1 - pow(-2 * t + 2, 3) / 2
    }
    
    private func createSmoothPath(from start: CLLocationCoordinate2D, to end: CLLocationCoordinate2D) -> [CLLocationCoordinate2D] {
        var waypoints: [CLLocationCoordinate2D] = []
        let steps = 8
        
        for i in 0...steps {
            let progress = Double(i) / Double(steps)
            let lat = start.latitude + (end.latitude - start.latitude) * progress
            let lng = start.longitude + (end.longitude - start.longitude) * progress
            waypoints.append(CLLocationCoordinate2D(latitude: lat, longitude: lng))
        }
        
        return waypoints
    }
    
    private func interpolateAlongPath(path: [CLLocationCoordinate2D], progress: Float) -> CLLocationCoordinate2D {
        guard !path.isEmpty else { return CLLocationCoordinate2D(latitude: 0, longitude: 0) }
        guard path.count > 1 else { return path[0] }
        
        let scaledProgress = Double(progress) * Double(path.count - 1)
        let index = Int(scaledProgress).clamped(to: 0...(path.count - 2))
        let segmentProgress = scaledProgress - Double(index)
        
        let start = path[index]
        let end = path[index + 1]
        
        let lat = start.latitude + (end.latitude - start.latitude) * segmentProgress
        let lng = start.longitude + (end.longitude - start.longitude) * segmentProgress
        
        return CLLocationCoordinate2D(latitude: lat, longitude: lng)
    }
    
    /**
     * Check if vehicle status allows animation
     * Only ACTIVE vehicles should animate, others should update position without animation
     */
    private func shouldAnimateBasedOnStatus(_ status: String) -> Bool {
        switch status.uppercased() {
        case "ACTIVE":
            return true
        case "IDLE", "STOPPED", "OFFLINE":
            return false
        default:
            return true // Default to allowing animation for unknown statuses
        }
    }
    
    /**
     * Update marker position without animation for non-active vehicles
     */
    private func updateMarkerPositionWithoutAnimation(vehicle: [String: Any], newPosition: CLLocationCoordinate2D) {
        guard let vehicleId = vehicle["id"] as? String,
              let marker = vehicleMarkers[vehicleId],
              let animationState = activeAnimations[vehicleId] else { return }
        
        // Stop any existing animation for this vehicle
        stopVehicleAnimation(vehicleId: vehicleId)
        
        // Update marker position immediately without animation
        marker.position = newPosition
        if let heading = vehicle["heading"] as? Float {
            marker.rotation = CLLocationDegrees(heading)
        }
        
        // Update animation state to reflect new position
        animationState.currentPosition = newPosition
        animationState.targetPosition = newPosition
        if let heading = vehicle["heading"] as? Float {
            animationState.currentHeading = heading
            animationState.targetHeading = heading
        }
        animationState.isAnimating = false
        
        let status = vehicle["status"] as? String ?? "UNKNOWN"
        print("✅ Updated \(status) vehicle \(vehicleId) position without animation to \(newPosition)")
    }
}

// MARK: - Extensions

extension Comparable {
    func clamped(to limits: ClosedRange<Self>) -> Self {
        return min(max(self, limits.lowerBound), limits.upperBound)
    }
}
