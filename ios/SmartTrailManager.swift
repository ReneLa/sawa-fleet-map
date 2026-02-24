import Foundation
import GoogleMaps
import UIKit

/**
 * Smart Trail Management System - Native iOS Implementation
 * Handles trail coordination, persistence, and intelligent movement prediction
 */
class SmartTrailManager {
    private let mapView: GMSMapView
    
    // MARK: - Constants
    private static let MAX_TRAIL_ROUNDS = 4
    private static let MOVEMENT_THRESHOLD_METERS = 5.0 // 5 meters minimum movement
    private static let PREDICTION_POINTS = 8
    private static let TRAIL_POLYLINE_WIDTH: CGFloat = 6.0
    private static let TRAIL_ALPHA: CGFloat = 0.7
    private static let MAX_RECENT_TRAILS_TO_SHOW = 2 // Show only the last 2 trail rounds to avoid crossing
    
    // MARK: - Configuration Flags
    private static let ENABLE_POLYLINE_DRAWING = false // Set to true to enable polyline drawing (paused by default)
    
    // MARK: - Data Structures
    enum MovementSignificance {
        case none, low, medium, high
    }
    
    enum MovementPattern {
        case stationary, linear, curved, erratic, routine
    }
    
    struct TrailRound {
        let timestamp: TimeInterval
        let coordinates: [CLLocationCoordinate2D]
        let movementSignificance: MovementSignificance
        let averageSpeed: Float
        let averageHeading: Float
    }
    
    struct SmartTrailData {
        var rounds: [TrailRound] = []
        var currentRoundIndex: Int = 0
        var lastSignificantMovement: TimeInterval = 0
        var movementConfidence: Float = 0.0
        var predictedPath: [CLLocationCoordinate2D] = []
    }
    
    struct MovementPrediction {
        let waypoints: [CLLocationCoordinate2D]
        let confidence: Float
        let duration: TimeInterval
        let pattern: MovementPattern
    }
    
    struct TrailDiffResult {
        let hasSignificantChange: Bool
        let changedCoordinates: [CLLocationCoordinate2D]
        let unchangedCoordinates: [CLLocationCoordinate2D]
        let totalMovementDistance: Double
    }
    
    struct TrailProcessingResult {
        let hasNewData: Bool
        let changedCoordinates: [CLLocationCoordinate2D]
        let movementSignificance: MovementSignificance
        let predictedPath: [CLLocationCoordinate2D]
        
        init(hasNewData: Bool, 
             changedCoordinates: [CLLocationCoordinate2D] = [],
             movementSignificance: MovementSignificance = .none,
             predictedPath: [CLLocationCoordinate2D] = []) {
            self.hasNewData = hasNewData
            self.changedCoordinates = changedCoordinates
            self.movementSignificance = movementSignificance
            self.predictedPath = predictedPath
        }
    }
    
    // MARK: - Properties
    private var vehicleTrailData: [String: SmartTrailData] = [:]
    private var activeTrailPolylines: [String: GMSPolyline] = [:]
    
    // MARK: - Initialization
    init(mapView: GMSMapView) {
        self.mapView = mapView
        print("🛤️ SmartTrailManager initialized")
    }
    
    // MARK: - Public Methods
    
    /**
     * Add new trail data for a vehicle with smart diffing
     */
    func addTrailData(vehicleId: String, 
                     newTrail: [CLLocationCoordinate2D],
                     vehicleSpeed: Float = 0.0,
                     vehicleHeading: Float = 0.0) -> TrailProcessingResult {
        var trailData = vehicleTrailData[vehicleId] ?? SmartTrailData()
        let currentTime = Date().timeIntervalSince1970
        
        // Get the most recent round for comparison
        let lastRound = trailData.rounds.last
        
        // Perform smart diffing
        let diffResult = performSmartDiff(previousTrail: lastRound?.coordinates ?? [], newTrail: newTrail)
        
        if diffResult.hasSignificantChange {
            // Create new trail round
            let movementSignificance = calculateMovementSignificance(diffResult: diffResult, vehicleSpeed: vehicleSpeed)
            let newRound = TrailRound(
                timestamp: currentTime,
                coordinates: newTrail,
                movementSignificance: movementSignificance,
                averageSpeed: vehicleSpeed,
                averageHeading: vehicleHeading
            )
            
            // Add to rounds with rotation - keep only the most recent MAX_TRAIL_ROUNDS entries
            if trailData.rounds.count >= Self.MAX_TRAIL_ROUNDS {
                trailData.rounds.removeFirst() // Remove oldest
                print("✂️ Removed oldest trail entry for \(vehicleId), keeping latest \(Self.MAX_TRAIL_ROUNDS) rounds")
            }
            trailData.rounds.append(newRound)
            
            // Ensure we never exceed the maximum to prevent memory accumulation
            while trailData.rounds.count > Self.MAX_TRAIL_ROUNDS {
                trailData.rounds.removeFirst()
                print("⚠️ Emergency trim: removed excess trail entry for \(vehicleId)")
            }
            
            if movementSignificance != .none {
                trailData.lastSignificantMovement = currentTime
            }
            
            // Update movement confidence
            updateMovementConfidence(trailData: &trailData)
            
            // Generate prediction if we have enough data
            if trailData.rounds.count >= 2 {
                trailData.predictedPath = generateMovementPrediction(trailData: trailData).waypoints
            }
            
            vehicleTrailData[vehicleId] = trailData
            
            print("🛤️ Added trail round for \(vehicleId) - Significance: \(movementSignificance), Confidence: \(trailData.movementConfidence)")
            
            return TrailProcessingResult(
                hasNewData: true,
                changedCoordinates: diffResult.changedCoordinates,
                movementSignificance: movementSignificance,
                predictedPath: trailData.predictedPath
            )
        }
        
        return TrailProcessingResult(hasNewData: false)
    }
    
    /**
     * Draw trail polyline for selected vehicle (only one at a time)
     * FIXED: Only draw the most recent trail data to avoid crossing polylines
     * PAUSED: Controlled by ENABLE_POLYLINE_DRAWING flag (default: false)
     */
    func drawTrailPolyline(vehicleId: String, isSelected: Bool) {
        // Check if polyline drawing is enabled
        guard Self.ENABLE_POLYLINE_DRAWING else {
            print("⏸️ Polyline drawing is paused (ENABLE_POLYLINE_DRAWING = false)")
            return
        }
        
        if isSelected {
            // Clear ALL existing polylines first (ensure only one vehicle has a polyline)
            clearAllPolylines()
            
            guard let trailData = vehicleTrailData[vehicleId],
                  !trailData.rounds.isEmpty else { return }
            
            // FIXED: Only use the most recent trail round to avoid crossing polylines
            // This prevents the issue where old trail data creates confusing crossing patterns
            let recentCoordinates = trailData.rounds.last?.coordinates ?? []
            
            guard recentCoordinates.count >= 2 else { return }
            
            // Create path with only the most recent trail data
            let path = GMSMutablePath()
            for coordinate in recentCoordinates {
                path.add(coordinate)
            }
            
            // Create smooth gradient polyline with rounded edges
            let polyline = GMSPolyline(path: path)
            polyline.strokeWidth = Self.TRAIL_POLYLINE_WIDTH
            polyline.strokeColor = UIColor(red: 66/255, green: 165/255, blue: 245/255, alpha: Self.TRAIL_ALPHA) // Material Blue
            polyline.geodesic = true
            // iOS automatically provides smooth rounded rendering
            polyline.map = mapView
            
            activeTrailPolylines[vehicleId] = polyline
            
            print("✅ Drew trail polyline for selected vehicle \(vehicleId) with \(recentCoordinates.count) points (most recent trail only - no crossing polylines)")
        } else {
            // Remove polyline for this specific vehicle
            activeTrailPolylines[vehicleId]?.map = nil
            activeTrailPolylines.removeValue(forKey: vehicleId)
            print("❌ Removed trail polyline for deselected vehicle \(vehicleId)")
        }
    }
    
    /**
     * Update trail polyline dynamically as new data comes in (only for selected vehicle)
     * FIXED: Only show the most recent trail data to avoid crossing polylines
     * PAUSED: Controlled by ENABLE_POLYLINE_DRAWING flag (default: false)
     */
    func updateTrailPolyline(vehicleId: String) {
        // Check if polyline drawing is enabled
        guard Self.ENABLE_POLYLINE_DRAWING else {
            return // Silently skip if polyline drawing is paused
        }
        
        // Only update if this vehicle currently has a polyline (i.e., is selected)
        guard let existingPolyline = activeTrailPolylines[vehicleId],
              let trailData = vehicleTrailData[vehicleId],
              !trailData.rounds.isEmpty else { return }
        
        // FIXED: Only use the most recent trail round to avoid crossing polylines
        let recentCoordinates = trailData.rounds.last?.coordinates ?? []
        
        // Remove old polyline and create new one
        existingPolyline.map = nil
        
        if recentCoordinates.count >= 2 {
            let path = GMSMutablePath()
            for coordinate in recentCoordinates {
                path.add(coordinate)
            }
            
            let newPolyline = GMSPolyline(path: path)
            newPolyline.strokeWidth = Self.TRAIL_POLYLINE_WIDTH
            newPolyline.strokeColor = UIColor(red: 66/255, green: 165/255, blue: 245/255, alpha: Self.TRAIL_ALPHA)
            newPolyline.geodesic = true
            newPolyline.map = mapView
            
            activeTrailPolylines[vehicleId] = newPolyline
            
            print("🔄 Updated trail polyline for selected vehicle \(vehicleId) with \(recentCoordinates.count) points (most recent trail only)")
        } else {
            activeTrailPolylines.removeValue(forKey: vehicleId)
            print("❌ Removed trail polyline for \(vehicleId) (insufficient coordinates)")
        }
    }
    
    /**
     * Get smart trail data for a vehicle
     */
    func getTrailData(vehicleId: String) -> SmartTrailData? {
        return vehicleTrailData[vehicleId]
    }
    
    /**
     * Clear all polylines (used when switching selected vehicle)
     */
    private func clearAllPolylines() {
        for polyline in activeTrailPolylines.values {
            polyline.map = nil
        }
        activeTrailPolylines.removeAll()
        print("🧹 Cleared all trail polylines")
    }

    /**
     * Clear all trail data and polylines
     */
    func clearAllTrails() {
        clearAllPolylines()
        vehicleTrailData.removeAll()
        print("🧹 Cleared all trail data and polylines")
    }
    
    /**
     * Clear trail for specific vehicle
     */
    func clearVehicleTrail(vehicleId: String) {
        activeTrailPolylines[vehicleId]?.map = nil
        activeTrailPolylines.removeValue(forKey: vehicleId)
        vehicleTrailData.removeValue(forKey: vehicleId)
        print("🧹 Cleared trail data and polyline for vehicle: \(vehicleId)")
    }
    
    /**
     * Clear only the polyline when vehicle is deselected (keep trail data for movement)
     * This ensures trail data is preserved for smooth vehicle movement animations
     */
    func clearPolylineOnDeselection(vehicleId: String) {
        // Remove only the polyline visualization, keep trail data for movement
        activeTrailPolylines[vehicleId]?.map = nil
        activeTrailPolylines.removeValue(forKey: vehicleId)
        
        print("🧹 Hidden polyline on deselection for vehicle: \(vehicleId) (trail data kept for movement)")
    }
    
    /**
     * Keep only the most recent trail entries (limit to MAX_TRAIL_ROUNDS)
     * This ensures we don't accumulate too much historical data
     */
    func trimTrailHistory(vehicleId: String) {
        guard var trailData = vehicleTrailData[vehicleId] else { return }
        
        if trailData.rounds.count > Self.MAX_TRAIL_ROUNDS {
            // Keep only the most recent MAX_TRAIL_ROUNDS entries
            let excessCount = trailData.rounds.count - Self.MAX_TRAIL_ROUNDS
            trailData.rounds.removeFirst(excessCount)
            vehicleTrailData[vehicleId] = trailData
            
            print("✂️ Trimmed \(excessCount) old trail entries for vehicle: \(vehicleId), kept latest \(trailData.rounds.count)")
        }
    }
    
    /**
     * Automatically trim trails for all vehicles to prevent memory accumulation
     * Call this periodically or when memory usage is high
     */
    func trimAllVehicleTrails() {
        for vehicleId in vehicleTrailData.keys {
            trimTrailHistory(vehicleId: vehicleId)
        }
        print("🧹 Trimmed trail history for all \(vehicleTrailData.count) vehicles")
    }
    
    /**
     * Clear old trails that haven't been updated in a while
     * This helps prevent memory leaks for vehicles that are no longer active
     */
    func clearStaleTrails(olderThanSeconds: TimeInterval = 300) { // 5 minutes default
        let currentTime = Date().timeIntervalSince1970
        let cutoffTime = currentTime - olderThanSeconds
        
        var clearedCount = 0
        for (vehicleId, trailData) in vehicleTrailData {
            if trailData.lastSignificantMovement < cutoffTime {
                // Clear trail data for stale vehicle
                vehicleTrailData.removeValue(forKey: vehicleId)
                // Also clear any active polyline
                activeTrailPolylines[vehicleId]?.map = nil
                activeTrailPolylines.removeValue(forKey: vehicleId)
                clearedCount += 1
            }
        }
        
        if clearedCount > 0 {
            print("🧹 Cleared stale trail data for \(clearedCount) vehicles older than \(olderThanSeconds) seconds")
        }
    }
    
    /**
     * Cleanup resources
     */
    func cleanup() {
        clearAllTrails()
    }
    
    // MARK: - Private Methods
    
    /**
     * Perform smart coordinate diffing
     */
    private func performSmartDiff(previousTrail: [CLLocationCoordinate2D], 
                                 newTrail: [CLLocationCoordinate2D]) -> TrailDiffResult {
        if previousTrail.isEmpty {
            return TrailDiffResult(
                hasSignificantChange: !newTrail.isEmpty,
                changedCoordinates: newTrail,
                unchangedCoordinates: [],
                totalMovementDistance: 0.0
            )
        }
        
        var changedCoords: [CLLocationCoordinate2D] = []
        var unchangedCoords: [CLLocationCoordinate2D] = []
        var totalMovement = 0.0
        
        for newCoord in newTrail {
            let closestDistance = previousTrail.compactMap { prevCoord in
                calculateDistance(from: prevCoord, to: newCoord)
            }.min() ?? Double.greatestFiniteMagnitude
            
            if closestDistance > Self.MOVEMENT_THRESHOLD_METERS {
                changedCoords.append(newCoord)
                totalMovement += closestDistance
            } else {
                unchangedCoords.append(newCoord)
            }
        }
        
        return TrailDiffResult(
            hasSignificantChange: !changedCoords.isEmpty && totalMovement > Self.MOVEMENT_THRESHOLD_METERS,
            changedCoordinates: changedCoords,
            unchangedCoordinates: unchangedCoords,
            totalMovementDistance: totalMovement
        )
    }
    
    /**
     * Calculate movement significance based on various factors
     */
    private func calculateMovementSignificance(diffResult: TrailDiffResult, vehicleSpeed: Float) -> MovementSignificance {
        let movementDistance = diffResult.totalMovementDistance
        let totalCoords = diffResult.changedCoordinates.count + diffResult.unchangedCoordinates.count
        let changeRatio = totalCoords > 0 ? Float(diffResult.changedCoordinates.count) / Float(totalCoords) : 0
        
        switch true {
        case movementDistance < Self.MOVEMENT_THRESHOLD_METERS:
            return .none
        case movementDistance > 50 || vehicleSpeed > 30:
            return .high
        case movementDistance > 20 || vehicleSpeed > 15:
            return .medium
        case movementDistance > Self.MOVEMENT_THRESHOLD_METERS || changeRatio > 0.3:
            return .low
        default:
            return .none
        }
    }
    
    /**
     * Update movement confidence based on historical data
     */
    private func updateMovementConfidence(trailData: inout SmartTrailData) {
        let recentRounds = Array(trailData.rounds.suffix(3))
        guard recentRounds.count >= 2 else {
            trailData.movementConfidence = 0.1
            return
        }
        
        let significantRounds = recentRounds.filter { $0.movementSignificance != .none }.count
        let consistencyFactor = Float(significantRounds) / Float(recentRounds.count)
        let timeFactor = calculateTimeFactor(rounds: recentRounds)
        
        trailData.movementConfidence = min(1.0, max(0.0, consistencyFactor * 0.7 + timeFactor * 0.3))
    }
    
    /**
     * Calculate time-based confidence factor
     */
    private func calculateTimeFactor(rounds: [TrailRound]) -> Float {
        guard rounds.count >= 2 else { return 0 }
        
        let timeDiffs = zip(rounds, rounds.dropFirst()).map { $1.timestamp - $0.timestamp }
        let avgTimeDiff = timeDiffs.reduce(0, +) / Double(timeDiffs.count)
        
        // Higher confidence for consistent timing (6-10 seconds is optimal)
        switch avgTimeDiff {
        case 5...12: return 1.0  // 5-12 seconds
        case 3...15: return 0.8  // 3-15 seconds
        case ...20: return 0.6   // Less than 20 seconds
        default: return 0.3      // Very irregular timing
        }
    }
    
    /**
     * Generate intelligent movement prediction
     */
    private func generateMovementPrediction(trailData: SmartTrailData) -> MovementPrediction {
        guard trailData.rounds.count >= 2 else {
            return MovementPrediction(
                waypoints: [],
                confidence: 0,
                duration: 0,
                pattern: .stationary
            )
        }
        
        let recentRounds = Array(trailData.rounds.suffix(3))
        let movementPattern = analyzeMovementPattern(rounds: recentRounds)
        
        let baseWaypoints: [CLLocationCoordinate2D]
        switch movementPattern {
        case .linear:
            baseWaypoints = generateLinearPrediction(rounds: recentRounds)
        case .curved:
            baseWaypoints = generateCurvedPrediction(rounds: recentRounds)
        case .routine:
            baseWaypoints = generateRoutinePrediction(rounds: recentRounds)
        default:
            baseWaypoints = generateBasicPrediction(rounds: recentRounds)
        }
        
        let smoothedWaypoints = smoothPredictionPath(waypoints: baseWaypoints)
        let duration = calculatePredictionDuration(waypoints: smoothedWaypoints, 
                                                  averageSpeed: trailData.rounds.last?.averageSpeed ?? 0)
        
        return MovementPrediction(
            waypoints: Array(smoothedWaypoints.prefix(Self.PREDICTION_POINTS)),
            confidence: trailData.movementConfidence,
            duration: duration,
            pattern: movementPattern
        )
    }
    
    /**
     * Analyze movement pattern from recent rounds
     */
    private func analyzeMovementPattern(rounds: [TrailRound]) -> MovementPattern {
        guard rounds.count >= 2 else { return .stationary }
        
        let speeds = rounds.map { $0.averageSpeed }
        let headings = rounds.map { $0.averageHeading }
        
        let speedVariation = calculateVariation(values: speeds)
        let headingVariation = calculateVariation(values: headings)
        
        switch true {
        case speeds.allSatisfy({ $0 < 5 }):
            return .stationary
        case headingVariation < 15 && speedVariation < 10:
            return .linear
        case headingVariation < 45:
            return .curved
        case speedVariation > 20 || headingVariation > 60:
            return .erratic
        default:
            return .routine
        }
    }
    
    /**
     * Generate linear movement prediction
     */
    private func generateLinearPrediction(rounds: [TrailRound]) -> [CLLocationCoordinate2D] {
        guard rounds.count >= 2,
              let lastPos = rounds.last?.coordinates.last,
              let prevPos = rounds[rounds.count - 2].coordinates.last else { return [] }
        
        let deltaLat = lastPos.latitude - prevPos.latitude
        let deltaLng = lastPos.longitude - prevPos.longitude
        
        var waypoints: [CLLocationCoordinate2D] = []
        for i in 1...Self.PREDICTION_POINTS {
            let factor = Double(i) * 0.3 // Predict 30% step forward each time
            waypoints.append(CLLocationCoordinate2D(
                latitude: lastPos.latitude + deltaLat * factor,
                longitude: lastPos.longitude + deltaLng * factor
            ))
        }
        
        return waypoints
    }
    
    /**
     * Generate curved movement prediction using bezier interpolation
     */
    private func generateCurvedPrediction(rounds: [TrailRound]) -> [CLLocationCoordinate2D] {
        guard rounds.count >= 3 else { return generateLinearPrediction(rounds: rounds) }
        
        let controlPoints = rounds.suffix(3).compactMap { $0.coordinates.last }
        guard controlPoints.count == 3 else { return generateLinearPrediction(rounds: rounds) }
        
        var waypoints: [CLLocationCoordinate2D] = []
        for i in 1...Self.PREDICTION_POINTS {
            let t = Float(i) / Float(Self.PREDICTION_POINTS)
            let point = calculateBezierPoint(controlPoints: controlPoints, t: t)
            waypoints.append(point)
        }
        
        return waypoints
    }
    
    /**
     * Generate basic prediction (fallback)
     */
    private func generateBasicPrediction(rounds: [TrailRound]) -> [CLLocationCoordinate2D] {
        return generateLinearPrediction(rounds: rounds)
    }
    
    /**
     * Generate routine prediction (for known patterns)
     */
    private func generateRoutinePrediction(rounds: [TrailRound]) -> [CLLocationCoordinate2D] {
        return generateLinearPrediction(rounds: rounds)
    }
    
    /**
     * Smooth prediction path
     */
    private func smoothPredictionPath(waypoints: [CLLocationCoordinate2D]) -> [CLLocationCoordinate2D] {
        guard waypoints.count >= 3, let firstPoint = waypoints.first else { return waypoints }
        
        var smoothed: [CLLocationCoordinate2D] = [firstPoint]
        
        for i in 1..<(waypoints.count - 1) {
            let prev = waypoints[i - 1]
            let current = waypoints[i]
            let next = waypoints[i + 1]
            
            let smoothedLat = (prev.latitude + 2 * current.latitude + next.latitude) / 4
            let smoothedLng = (prev.longitude + 2 * current.longitude + next.longitude) / 4
            
            smoothed.append(CLLocationCoordinate2D(latitude: smoothedLat, longitude: smoothedLng))
        }
        
        if let lastPoint = waypoints.last {
            smoothed.append(lastPoint)
        }
        return smoothed
    }
    
    // MARK: - Helper Functions
    
    private func calculateDistance(from: CLLocationCoordinate2D, to: CLLocationCoordinate2D) -> Double {
        let fromLocation = CLLocation(latitude: from.latitude, longitude: from.longitude)
        let toLocation = CLLocation(latitude: to.latitude, longitude: to.longitude)
        return fromLocation.distance(from: toLocation)
    }
    
    private func calculateVariation(values: [Float]) -> Float {
        guard values.count >= 2 else { return 0 }
        
        let mean = values.reduce(0, +) / Float(values.count)
        let variance = values.map { pow($0 - mean, 2) }.reduce(0, +) / Float(values.count)
        return sqrt(variance)
    }
    
    private func calculateBezierPoint(controlPoints: [CLLocationCoordinate2D], t: Float) -> CLLocationCoordinate2D {
        guard controlPoints.count == 3 else { fatalError("Need exactly 3 control points") }
        
        let u = 1 - t
        let tt = t * t
        let uu = u * u
        
        let lat = Double(uu) * controlPoints[0].latitude +
                  Double(2 * u * t) * controlPoints[1].latitude +
                  Double(tt) * controlPoints[2].latitude
        let lng = Double(uu) * controlPoints[0].longitude +
                  Double(2 * u * t) * controlPoints[1].longitude +
                  Double(tt) * controlPoints[2].longitude
        
        return CLLocationCoordinate2D(latitude: lat, longitude: lng)
    }
    
    private func calculatePredictionDuration(waypoints: [CLLocationCoordinate2D], averageSpeed: Float) -> TimeInterval {
        guard waypoints.count >= 2, averageSpeed > 0 else { return 6.0 } // Default 6 seconds
        
        var totalDistance = 0.0
        for i in 1..<waypoints.count {
            totalDistance += calculateDistance(from: waypoints[i - 1], to: waypoints[i])
        }
        
        // Convert speed from km/h to m/s and calculate time
        let speedMs = Double(averageSpeed) * 1000 / 3600
        let duration = totalDistance / speedMs
        
        return max(2.0, min(10.0, duration)) // 2-10 seconds
    }
}
