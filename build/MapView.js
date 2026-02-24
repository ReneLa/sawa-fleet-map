import React from "react";
import { requireNativeViewManager } from "expo-modules-core";
const NativeMapView = requireNativeViewManager("SawaFleetMap");
export const MapView = (props) => {
    // Convert vehicles to the format expected by native side
    const formattedVehicles = props.vehicles?.map((vehicle) => ({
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
    return (<NativeMapView style={[{ flex: 1 }, props.style]} vehicles={formattedVehicles} polylines={props.polylines || []} selectedVehicleId={props.selectedVehicleId} highlightedSegmentId={props.highlightedSegmentId} defaultMap={props.defaultMap || 1} activeStatus={props.activeStatus} modalHeight={props.modalHeight || 0} {...props}/>);
};
export default MapView;
//# sourceMappingURL=MapView.js.map