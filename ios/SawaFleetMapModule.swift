import ExpoModulesCore
import GoogleMaps

public class SawaFleetMapModule: Module {

  public func definition() -> ModuleDefinition {

    Name("SawaFleetMap")

    OnCreate {
      // Initialize Google Maps with API key
      if let apiKey = Bundle.main.object(forInfoDictionaryKey: "GMSApiKey") as? String {
        GMSServices.provideAPIKey(apiKey)
      }
    }

    Function("getApiKey") { () -> String in
      return Bundle.main.object(forInfoDictionaryKey: "GMSApiKey") as? String ?? "api-key"
    }

    View(SawaFleetMapView.self) {
      Events("onMapReady", "onVehiclePress", "onZoomChange")

      Prop("vehicles") { (view: SawaFleetMapView, vehicles: [Dictionary<String, Any>]) in
        view.updateVehicles(vehicles: vehicles)
      }

      Prop("focusVehicleId") { (view: SawaFleetMapView, vehicleId: String?) in
        if let id = vehicleId {
          view.focusVehicle(vehicleId: id)
        }
      }

      Prop("polylines") { (view: SawaFleetMapView, polylines: [Dictionary<String, Any>]) in
        view.updatePolylines(polylines: polylines)
      }

      Prop("highlightedSegmentId") { (view: SawaFleetMapView, segmentId: String?) in
        view.highlightSegment(segmentId: segmentId)
      }

      Prop("selectedVehicleId") { (view: SawaFleetMapView, selectedVehicleId: String?) in
        view.setSelectedVehicle(vehicleId: selectedVehicleId)
      }

      Prop("defaultMap") { (view: SawaFleetMapView, defaultMap: Int) in
        view.setMapStyle(styleType: defaultMap)
      }

      Prop("activeStatus") { (view: SawaFleetMapView, activeStatus: String?) in
        view.setActiveStatusFilter(activeStatus: activeStatus)
      }

      Prop("modalHeight") { (view: SawaFleetMapView, modalHeight: CGFloat) in
        view.setModalHeight(modalHeight: modalHeight)
      }
    }


  }
}
