export type Coordinate = {
    latitude: number;
    longitude: number;
};
export type PolylineSegment = {
    id: string;
    segment_id: string;
    coordinates: Coordinate[];
    highlighted?: boolean;
};
export type MapStyleType = 1 | 2;
export type ActiveStatusFilter = "green" | "yellow" | "red" | undefined;
export type Vehicle = {
    id: string;
    numberPlate: string;
    name: string;
    status: string;
    latitude: number;
    longitude: number;
    heading: number;
    speed?: number;
    icon?: string;
    driverName?: string;
    lastUpdate?: number;
    trail?: Coordinate[];
    movedAt?: number;
    online?: boolean;
    polylines?: PolylineSegment[];
    lastMovementTime?: number;
    predictedPath?: Coordinate[];
    movementHistory?: Coordinate[];
};
export type VehiclePressEvent = {
    id: string;
    action: string;
    vehicle: Vehicle;
};
export type SawaFleetMapModuleEvents = {
    onVehiclePress: (params: VehiclePressEvent) => void;
    onSegmentHighlight?: (segmentId: string) => void;
};
export type AnimationState = {
    vehicleId: string;
    status: "moving" | "idle" | "stopped";
    currentPath: Coordinate[];
    duration: number;
    priority: "high" | "medium" | "low";
    progress: number;
    startTime: number;
    currentHeading?: number;
    targetHeading?: number;
    headingAnimationProgress?: number;
};
export type MovementPrediction = {
    waypoints: Coordinate[];
    duration: number;
    accuracy: "high" | "medium" | "low";
    confidence: number;
};
export type PerformanceMetrics = {
    activeAnimationsCount: number;
    frameDrops: number;
    memoryUsage: number;
    averageProcessingTime: number;
};
export type AnimationConfig = {
    maxConcurrent: number;
    staggerDelay: number;
    predictionAccuracy: "high" | "medium" | "low";
    enablePerformanceMonitoring: boolean;
    headingAnimationDuration?: number;
    headingAnimationEasing?: "linear" | "easeInOut" | "easeOut";
};
//# sourceMappingURL=SawaFleetMap.types.d.ts.map