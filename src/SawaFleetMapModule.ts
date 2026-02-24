import { requireNativeModule } from "expo-modules-core";
import { SawaFleetMapModuleEvents } from "./SawaFleetMap.types";

export interface SawaFleetMapModuleInterface {
  getApiKey(): string;
  addListener: (
    eventName: keyof SawaFleetMapModuleEvents,
    listener: any
  ) => any;
}

export default requireNativeModule<SawaFleetMapModuleInterface>("SawaFleetMap");
