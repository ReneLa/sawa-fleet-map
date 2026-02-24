import MapView from "./MapView";
import SawaFleetMapModule from "./SawaFleetMapModule";
export function addVehiclePressListener(listener) {
    return SawaFleetMapModule.addListener("onVehiclePress", listener);
}
export function getApiKey() {
    return SawaFleetMapModule.getApiKey();
}
export { MapView };
//# sourceMappingURL=index.js.map