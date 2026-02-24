package expo.modules.sawafleetmap

import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.kotlin.Promise
import android.content.pm.PackageManager
import androidx.core.os.bundleOf

class SawaFleetMapModule : Module() {

  override fun definition() = ModuleDefinition {
    Name("SawaFleetMap")

    Function("getApiKey") {
      val applicationInfo = appContext?.reactContext?.packageManager?.getApplicationInfo(
        appContext?.reactContext?.packageName.toString(), 
        PackageManager.GET_META_DATA
      )
      
      return@Function applicationInfo?.metaData?.getString("com.google.android.geo.API_KEY") ?: "api-key"
    }

    View(SawaFleetMapView::class) {
      Name("SawaFleetMapView")

      // Register the event - this is correct
      Events("onVehiclePress")
      
      // Props for the map view
      Prop("vehicles") { view: SawaFleetMapView, vehicles: List<Map<String, Any>> ->
        view.updateVehicles(vehicles)
      }
      
      Prop("focusVehicleId") { view: SawaFleetMapView, vehicleId: String? ->
        vehicleId?.let { view.focusVehicle(it) }
      }

      Prop("polylines") { view: SawaFleetMapView, polylines: List<Map<String, Any>> ->
        view.updatePolylines(polylines)
      }

      Prop("highlightedSegmentId") { view: SawaFleetMapView, segmentId: String? ->
        view.highlightSegment(segmentId)
      }

      Prop("selectedVehicleId") { view: SawaFleetMapView, selectedVehicleId: String? ->
        view.setSelectedVehicle(selectedVehicleId)
      }

      Prop("defaultMap") { view: SawaFleetMapView, defaultMap: Int ->
        view.setMapStyle(defaultMap)
      }

      Prop("activeStatus") { view: SawaFleetMapView, activeStatus: String? ->
        view.setActiveStatusFilter(activeStatus)
      }

      Prop("modalHeight") { view: SawaFleetMapView, modalHeight: Float ->
        view.setModalHeight(modalHeight)
      }
    }
  }

  // Remove the emitVehiclePressEvent method - it's not needed anymore
}