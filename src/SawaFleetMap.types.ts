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

export type MapStyleType = 1 | 2; // 1 = Google default, 2 = Custom style

// Status filter type - aligns with vehicle marker colors
// green: show only moving/active vehicles
// yellow: show only stopped/idle vehicles
// red: show only offline vehicles
// undefined: show all vehicles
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
  trail?: Coordinate[]; // Changed from latestPositions (string) to trail (array of coords)
  movedAt?: number; // Timestamp when vehicle last moved
  online?: boolean; // Vehicle online status
  polylines?: PolylineSegment[];
  // Animation and prediction properties
  lastMovementTime?: number; // Last time vehicle moved (for animation scheduling)
  predictedPath?: Coordinate[]; // Predicted future path for smooth animation
  movementHistory?: Coordinate[]; // Historical movement data for prediction
};

// Remove VehiclePolyline - we'll use direct polylines prop instead

export type VehiclePressEvent = {
  id: string;
  action: string;
  vehicle: Vehicle;
};

export type SawaFleetMapModuleEvents = {
  onVehiclePress: (params: VehiclePressEvent) => void;
  onSegmentHighlight?: (segmentId: string) => void;
};

// Animation-related types for smooth heading changes
export type AnimationState = {
  vehicleId: string;
  status: "moving" | "idle" | "stopped";
  currentPath: Coordinate[];
  duration: number;
  priority: "high" | "medium" | "low";
  progress: number;
  startTime: number;
  currentHeading?: number; // Current heading for smooth rotation
  targetHeading?: number; // Target heading for smooth rotation
  headingAnimationProgress?: number; // Progress of heading animation (0-1)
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
  headingAnimationDuration?: number; // Duration for smooth heading changes (ms)
  headingAnimationEasing?: "linear" | "easeInOut" | "easeOut"; // Easing function for heading
};
