import React from "react";
import { ViewStyle } from "react-native";
import { requireNativeViewManager } from "expo-modules-core";

import {
  Vehicle,
  VehiclePressEvent,
  PolylineSegment,
  MapStyleType,
  ActiveStatusFilter
} from "./SawaFleetMap.types";

export interface MapViewProps {
  vehicles?: Vehicle[];
  focusVehicleId?: string;
  polylines?: PolylineSegment[];
  selectedVehicleId?: string;
  highlightedSegmentId?: string;
  defaultMap?: MapStyleType; // 1 = Google default, 2 = Custom style (default: 1)
  activeStatus?: ActiveStatusFilter; // Filter vehicles by status: green (active), yellow (stopped), red (offline), undefined (all)
  modalHeight?: number; // Optional height of modal/overlay covering the map (in points/dp). Used to adjust camera centering to keep markers visible above the modal
  onMapReady?: () => void;
  onVehiclePress?: (event: { nativeEvent: VehiclePressEvent }) => void;
  onHighlightSegment?: (segmentId: string) => void;
  style?: ViewStyle;
}

const NativeMapView = requireNativeViewManager("SawaFleetMap");

export const MapView: React.FC<MapViewProps> = (props) => {
  // Convert vehicles to the format expected by native side
  const formattedVehicles =
    props.vehicles?.map((vehicle) => ({
      id: vehicle.id,
      name: vehicle.name,
      numberPlate: vehicle.numberPlate,
      latitude: vehicle.latitude,
      longitude: vehicle.longitude,
      heading: vehicle.heading || 0,
      speed: vehicle.speed || 0,
      status: vehicle.status || "active",
      driverName: vehicle.driverName,
      lastUpdate: vehicle.lastUpdate || Date.now(),
      trail: vehicle.trail || [], // New trail property as array of coordinates
      movedAt: vehicle.movedAt || vehicle.lastUpdate || Date.now(),
      online: vehicle.online !== undefined ? vehicle.online : true
    })) || [];

  return (
    <NativeMapView
      style={[{ flex: 1 }, props.style]}
      vehicles={formattedVehicles}
      polylines={props.polylines || []}
      selectedVehicleId={props.selectedVehicleId}
      highlightedSegmentId={props.highlightedSegmentId}
      defaultMap={props.defaultMap || 1}
      activeStatus={props.activeStatus}
      modalHeight={props.modalHeight || 0}
      {...props}
    />
  );
};

export default MapView;
