import { EventSubscription } from "expo-modules-core";
import MapView from "./MapView";
import { VehiclePressEvent, Vehicle, PolylineSegment, Coordinate, ActiveStatusFilter } from "./SawaFleetMap.types";
export declare function addVehiclePressListener(listener: (event: VehiclePressEvent) => void): EventSubscription;
export declare function getApiKey(): string;
export { MapView, Vehicle, VehiclePressEvent, PolylineSegment, Coordinate, ActiveStatusFilter };
//# sourceMappingURL=index.d.ts.map