import { SawaFleetMapModuleEvents } from "./SawaFleetMap.types";
export interface SawaFleetMapModuleInterface {
    getApiKey(): string;
    addListener: (eventName: keyof SawaFleetMapModuleEvents, listener: any) => any;
}
declare const _default: SawaFleetMapModuleInterface;
export default _default;
//# sourceMappingURL=SawaFleetMapModule.d.ts.map