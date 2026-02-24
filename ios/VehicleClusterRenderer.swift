import Foundation
import GoogleMaps
import GoogleMapsUtils
import UIKit

final class VehicleClusterRenderer: GMUDefaultClusterRenderer, GMUClusterRendererDelegate {
  weak var mapViewRef: GMSMapView?
  var selectedVehicleId: String?

  override init(mapView: GMSMapView, clusterIconGenerator: GMUClusterIconGenerator) {
    self.mapViewRef = mapView
    super.init(mapView: mapView, clusterIconGenerator: clusterIconGenerator)
    minimumClusterSize = 2
    animatesClusters = true
    self.delegate = self
  }

  override func shouldRender(as cluster: GMUCluster, atZoom zoom: Float) -> Bool {
    // Cluster at FAR_VIEW, MEDIUM_VIEW, and CLOSE_VIEW (zoom 0-14)
    // Match the clustering behavior defined in ClusterManager
    if zoom <= 14.0 { return cluster.count > 1 }
    return false
  }

  // GMUClusterRendererDelegate method
  func renderer(_ renderer: GMUClusterRenderer, willRenderMarker marker: GMSMarker) {
    guard let mapView = mapViewRef else { return }
    // Single item marker customization
    if let item = marker.userData as? VehicleClusterItem {
      // Fixed size: 30pt width x 50pt height (matches Android implementation)
      let targetWidth: CGFloat = 30.0
      let targetHeight: CGFloat = 50.0
      let status = (item.vehicle["status"] as? String) ?? "ACTIVE"
      let iconURL = item.vehicle["icon"] as? String

      // Set synchronous placeholder immediately to prevent default pin flicker
      if let placeholderIcon = VehicleIconCache.shared.loadLocalAsset(
        for: status,
        targetWidth: targetWidth,
        targetHeight: targetHeight
      ) {
        marker.icon = placeholderIcon
      }

      // Load icon from URL or use cached local asset
      VehicleIconCache.shared.loadIcon(
        iconURL: iconURL,
        status: status,
        targetWidth: targetWidth,
        targetHeight: targetHeight
      ) { [weak marker] icon in
        // Ensure marker still exists and icon is valid
        guard let marker = marker, let icon = icon else { return }

        // Update icon on main thread - GMSMarker handles the refresh automatically
        DispatchQueue.main.async {
          marker.icon = icon
        }
      }

      let heading = (item.vehicle["heading"] as? Double) ?? 0.0
      marker.rotation = heading
      marker.groundAnchor = CGPoint(x: 0.5, y: 0.5)
      marker.userData = item.vehicleId
      // Hide bottom callouts when selected
      if let selectedId = selectedVehicleId, selectedId == item.vehicleId {
        marker.title = ""
        marker.snippet = ""
      } else {
        marker.title = item.title
        marker.snippet = item.snippet
      }
    }
  }
}


