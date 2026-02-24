import Foundation
import UIKit

/**
 * Performance Tier Detector - iOS Implementation
 * 
 * Strategy:
 * - HIGH: iPhone 11 and newer, iPad Pro 2018+
 * - MEDIUM: iPhone 8-XS, iPad 2018+
 * - LOW: iPhone 7 and older, iPad older models
 */
class PerformanceDetector {
    
    enum PerformanceTier: String {
        case high = "HIGH"
        case medium = "MEDIUM"
        case low = "LOW"
    }
    
    struct PerformanceConfig {
        let tier: PerformanceTier
        let maxConcurrentAnimations: Int
        let targetFrameInterval: TimeInterval // seconds between frames
        let clusteringAlwaysEnabled: Bool
        let enableTilt: Bool
        let polylineMaxPoints: Int
        let polylineSimplificationTolerance: Double
        let useCustomMapStyle: Bool
    }
    
    private static var cachedTier: PerformanceTier?
    private static var cachedConfig: PerformanceConfig?
    
    /**
     * Detect device performance tier
     */
    static func detectTier() -> PerformanceTier {
        if let cached = cachedTier {
            return cached
        }
        
        // Get device identifier
        let deviceModel = getDeviceModel()
        let totalRamMB = getTotalDeviceRam()
        let processorCount = ProcessInfo.processInfo.activeProcessorCount
        
        let tier: PerformanceTier
        
        // Detect based on device identifier and specs
        if isHighEndDevice(model: deviceModel, ram: totalRamMB, cores: processorCount) {
            tier = .high
        } else if isMidRangeDevice(model: deviceModel, ram: totalRamMB, cores: processorCount) {
            tier = .medium
        } else {
            tier = .low
        }
        
        cachedTier = tier
        
        print("""
            ┌─────────────────────────────────────────┐
            │ Performance Detection Results (iOS)     │
            ├─────────────────────────────────────────┤
            │ Device Model: \(deviceModel)
            │ Device RAM: \(totalRamMB)MB
            │ CPU Cores: \(processorCount)
            │ iOS Version: \(UIDevice.current.systemVersion)
            │ Tier: \(tier.rawValue)
            └─────────────────────────────────────────┘
            """)
        
        return tier
    }
    
    /**
     * Get optimized configuration for detected tier
     */
    static func getConfig() -> PerformanceConfig {
        if let cached = cachedConfig {
            return cached
        }
        
        let tier = detectTier()
        
        let config: PerformanceConfig
        
        switch tier {
        case .low:
            config = PerformanceConfig(
                tier: tier,
                maxConcurrentAnimations: 1,
                targetFrameInterval: 1.0 / 30.0, // ~30fps
                clusteringAlwaysEnabled: true,
                enableTilt: false,
                polylineMaxPoints: 20,
                polylineSimplificationTolerance: 0.0001,
                useCustomMapStyle: false
            )
            
        case .medium:
            config = PerformanceConfig(
                tier: tier,
                maxConcurrentAnimations: 3,
                targetFrameInterval: 1.0 / 45.0, // ~45fps
                clusteringAlwaysEnabled: false,
                enableTilt: true,
                polylineMaxPoints: 40,
                polylineSimplificationTolerance: 0.00005,
                useCustomMapStyle: false
            )
            
        case .high:
            config = PerformanceConfig(
                tier: tier,
                maxConcurrentAnimations: 6,
                targetFrameInterval: 1.0 / 60.0, // ~60fps
                clusteringAlwaysEnabled: false,
                enableTilt: true,
                polylineMaxPoints: 100,
                polylineSimplificationTolerance: 0.00001,
                useCustomMapStyle: true
            )
        }
        
        cachedConfig = config
        
        print("""
            Configuration for \(tier.rawValue):
            - Max animations: \(config.maxConcurrentAnimations)
            - Target FPS: \(Int(1.0 / config.targetFrameInterval))
            - Tilt enabled: \(config.enableTilt)
            - Polyline max points: \(config.polylineMaxPoints)
            - Custom map style: \(config.useCustomMapStyle)
            """)
        
        return config
    }
    
    // MARK: - Private Helpers
    
    private static func getDeviceModel() -> String {
        var systemInfo = utsname()
        uname(&systemInfo)
        let machineMirror = Mirror(reflecting: systemInfo.machine)
        let identifier = machineMirror.children.reduce("") { identifier, element in
            guard let value = element.value as? Int8, value != 0 else { return identifier }
            return identifier + String(UnicodeScalar(UInt8(value)))
        }
        return identifier
    }
    
    private static func getTotalDeviceRam() -> Int {
        return Int(ProcessInfo.processInfo.physicalMemory / (1024 * 1024)) // MB
    }
    
    private static func isHighEndDevice(model: String, ram: Int, cores: Int) -> Bool {
        // iPhone 11 and newer (iPhone12,x and higher)
        // iPad Pro 2018+ (iPad8,x and higher)
        // Or: 4GB+ RAM and 6+ cores
        
        let isModernIPhone = model.contains("iPhone") && 
                            (model.contains("12,") || model.contains("13,") || 
                             model.contains("14,") || model.contains("15,") || model.contains("16,"))
        
        let isModernIPad = model.contains("iPad") && 
                          (model.contains("8,") || model.contains("13,") || 
                           model.contains("14,") || model.contains("15,"))
        
        let hasHighSpecs = ram >= 4096 && cores >= 6
        
        return isModernIPhone || isModernIPad || hasHighSpecs
    }
    
    private static func isMidRangeDevice(model: String, ram: Int, cores: Int) -> Bool {
        // iPhone 8 - XS (iPhone10,x - iPhone11,x)
        // iPad 2018+ mid-range
        // Or: 2-4GB RAM and 4+ cores
        
        let isMidIPhone = model.contains("iPhone") && 
                         (model.contains("10,") || model.contains("11,"))
        
        let isMidIPad = model.contains("iPad") && 
                       (model.contains("6,") || model.contains("7,"))
        
        let hasMidSpecs = ram >= 2048 && cores >= 4
        
        return isMidIPhone || isMidIPad || hasMidSpecs
    }
    
    /**
     * Clear cache (for testing)
     */
    static func clearCache() {
        cachedTier = nil
        cachedConfig = nil
    }
}




