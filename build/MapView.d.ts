import React from "react";
import { ViewStyle } from "react-native";
import { Vehicle, VehiclePressEvent, PolylineSegment, MapStyleType, ActiveStatusFilter } from "./SawaFleetMap.types";
export interface MapViewProps {
    vehicles?: Vehicle[];
    focusVehicleId?: string;
    polylines?: PolylineSegment[];
    selectedVehicleId?: string;
    highlightedSegmentId?: string;
    defaultMap?: MapStyleType;
    activeStatus?: ActiveStatusFilter;
    modalHeight?: number;
    onMapReady?: () => void;
    onVehiclePress?: (event: {
        nativeEvent: VehiclePressEvent;
    }) => void;
    onHighlightSegment?: (segmentId: string) => void;
    style?: ViewStyle;
}
export declare const MapView: React.FC<MapViewProps>;
export default MapView;
//# sourceMappingURL=MapView.d.ts.map