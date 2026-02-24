import Foundation
import GoogleMaps
import GoogleMapsUtils

class VehicleClusterItem: NSObject, GMUClusterItem {
    let position: CLLocationCoordinate2D
    let vehicle: [String: Any]
    let vehicleId: String
    
    init(vehicle: [String: Any]) {
        guard let id = vehicle["id"] as? String,
              let lat = vehicle["latitude"] as? Double,
              let lng = vehicle["longitude"] as? Double else {
            // Use default values instead of crashing
            print("⚠️ Invalid vehicle data for clustering, using defaults")
            self.vehicleId = vehicle["id"] as? String ?? "unknown"
            self.vehicle = vehicle
            self.position = CLLocationCoordinate2D(latitude: 0, longitude: 0)
            super.init()
            return
        }
        
        self.vehicleId = id
        self.vehicle = vehicle
        self.position = CLLocationCoordinate2D(latitude: lat, longitude: lng)
        super.init()
    }
    
    var title: String? {
        return vehicle["name"] as? String ?? "Vehicle"
    }
    
    var snippet: String? {
        return vehicle["numberPlate"] as? String
    }
    
    // Get latestPositions for movement path
    var latestPositions: String? {
        return vehicle["latestPositions"] as? String
    }
    
    // Parse latestPositions string to coordinate array
    func getMovementPath() -> [CLLocationCoordinate2D] {
        guard let positions = latestPositions else { return [] }
        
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
}

struct VehicleCluster {
    let id: String
    let position: CLLocationCoordinate2D
    let count: Int
    let vehicles: [VehicleClusterItem]
}
