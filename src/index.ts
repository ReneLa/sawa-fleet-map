import { EventSubscription } from "expo-modules-core";
import MapView from "./MapView";
import SawaFleetMapModule from "./SawaFleetMapModule";
import {
  VehiclePressEvent,
  Vehicle,
  PolylineSegment,
  Coordinate,
  ActiveStatusFilter
} from "./SawaFleetMap.types";

export function addVehiclePressListener(
  listener: (event: VehiclePressEvent) => void
): EventSubscription {
  return SawaFleetMapModule.addListener("onVehiclePress", listener);
}

export function getApiKey(): string {
  return SawaFleetMapModule.getApiKey();
}

export {
  MapView,
  Vehicle,
  VehiclePressEvent,
  PolylineSegment,
  Coordinate,
  ActiveStatusFilter
};
