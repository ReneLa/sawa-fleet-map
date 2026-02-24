import Foundation
import UIKit

/**
 * High-performance icon cache for vehicle markers
 * Handles URL-based icons with disk + memory caching and fallback to local assets
 */
public class VehicleIconCache {
    public static let shared = VehicleIconCache()

    // Memory cache for quick access
    private var memoryCache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 100 // Cache up to 100 unique icons
        cache.totalCostLimit = 50 * 1024 * 1024 // 50MB memory limit
        return cache
    }()

    // Disk cache directory
    private let diskCacheURL: URL = {
        let cacheDir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let iconCacheDir = cacheDir.appendingPathComponent("VehicleIcons", isDirectory: true)
        try? FileManager.default.createDirectory(at: iconCacheDir, withIntermediateDirectories: true)
        return iconCacheDir
    }()

    // Track ongoing downloads to avoid duplicates
    private var activeDownloads = Set<String>()
    private let downloadQueue = DispatchQueue(label: "com.sawafleetmap.icondownload", attributes: .concurrent)
    private let lock = NSLock()

    private init() {
        // Clear old cache on init (optional - keeps cache fresh)
        clearOldCache()
    }

    /**
     * Load icon from URL with caching, or fallback to local asset
     * @param iconURL URL string for the vehicle icon
     * @param status Vehicle status for fallback ("ACTIVE", "OFFLINE", "IDLE")
     * @param targetWidth Target width in points
     * @param targetHeight Target height in points
     * @param completion Completion handler with the loaded icon
     */
    public func loadIcon(
        iconURL: String?,
        status: String,
        targetWidth: CGFloat,
        targetHeight: CGFloat,
        completion: @escaping (UIImage?) -> Void
    ) {
        // If no URL provided, use local asset immediately
        guard let urlString = iconURL, !urlString.isEmpty else {
            completion(loadLocalAsset(for: status, targetWidth: targetWidth, targetHeight: targetHeight))
            return
        }

        let cacheKey = "\(urlString)_\(Int(targetWidth))x\(Int(targetHeight))" as NSString

        // Check memory cache first (instant)
        if let cachedImage = memoryCache.object(forKey: cacheKey) {
            completion(cachedImage)
            return
        }

        // Check disk cache second (fast)
        if let diskImage = loadFromDiskCache(url: urlString, width: Int(targetWidth), height: Int(targetHeight)) {
            // Store in memory for next time
            memoryCache.setObject(diskImage, forKey: cacheKey)
            completion(diskImage)
            return
        }

        // Download from network (slow)
        downloadQueue.async { [weak self] in
            self?.downloadIcon(urlString: urlString, cacheKey: cacheKey, targetWidth: targetWidth, targetHeight: targetHeight, status: status, completion: completion)
        }
    }

    /**
     * Download icon from network
     */
    private func downloadIcon(
        urlString: String,
        cacheKey: NSString,
        targetWidth: CGFloat,
        targetHeight: CGFloat,
        status: String,
        completion: @escaping (UIImage?) -> Void
    ) {
        // Check if already downloading
        lock.lock()
        if activeDownloads.contains(urlString) {
            lock.unlock()
            // Return local asset while downloading
            DispatchQueue.main.async {
                completion(self.loadLocalAsset(for: status, targetWidth: targetWidth, targetHeight: targetHeight))
            }
            return
        }
        activeDownloads.insert(urlString)
        lock.unlock()

        guard let url = URL(string: urlString) else {
            lock.lock()
            activeDownloads.remove(urlString)
            lock.unlock()
            DispatchQueue.main.async {
                completion(self.loadLocalAsset(for: status, targetWidth: targetWidth, targetHeight: targetHeight))
            }
            return
        }

        let task = URLSession.shared.dataTask(with: url) { [weak self] data, response, error in
            guard let self = self else { return }

            defer {
                self.lock.lock()
                self.activeDownloads.remove(urlString)
                self.lock.unlock()
            }

            // Handle download failure
            if let error = error {
                print("❌ Failed to download icon from \(urlString): \(error.localizedDescription)")
                DispatchQueue.main.async {
                    completion(self.loadLocalAsset(for: status, targetWidth: targetWidth, targetHeight: targetHeight))
                }
                return
            }

            guard let data = data, let image = UIImage(data: data) else {
                print("❌ Invalid image data from \(urlString)")
                DispatchQueue.main.async {
                    completion(self.loadLocalAsset(for: status, targetWidth: targetWidth, targetHeight: targetHeight))
                }
                return
            }

            // Scale the image to exact target dimensions
            let scaledImage = self.scaleImageToSize(image, targetWidth: targetWidth, targetHeight: targetHeight)

            // Save to disk cache
            self.saveToDiskCache(image: scaledImage, url: urlString, width: Int(targetWidth), height: Int(targetHeight))

            // Save to memory cache
            self.memoryCache.setObject(scaledImage, forKey: cacheKey)

            print("✅ Downloaded and cached icon from \(urlString)")

            DispatchQueue.main.async {
                completion(scaledImage)
            }
        }
        task.resume()
    }

    /**
     * Load local asset as fallback (synchronous)
     * Public method for immediate placeholder loading to prevent marker flicker
     */
    public func loadLocalAsset(for status: String, targetWidth: CGFloat, targetHeight: CGFloat) -> UIImage? {
        let iconName: String
        switch status.uppercased() {
        case "ACTIVE", "MOVING":
            iconName = "car_active"
        case "OFFLINE":
            iconName = "car_offline"
        case "IDLE", "STOPPED":
            iconName = "car_stop"
        default:
            iconName = "car_active"
        }

        var carIcon: UIImage?
        if let loadedIcon = UIImage(named: iconName) {
            carIcon = loadedIcon
        } else {
            // Try loading from bundle
            if let bundlePath = Bundle.main.path(forResource: iconName, ofType: "png"),
               let loadedIcon = UIImage(contentsOfFile: bundlePath) {
                carIcon = loadedIcon
            }
        }

        guard let originalIcon = carIcon else {
            print("⚠️ Could not load local asset: \(iconName)")
            return nil
        }

        return scaleImageToSize(originalIcon, targetWidth: targetWidth, targetHeight: targetHeight)
    }

    /**
     * Scale image to exact target dimensions without screen scale multiplication
     * Creates icons at the exact specified size to prevent unexpected enlargement
     */
    private func scaleImageToSize(_ image: UIImage, targetWidth: CGFloat, targetHeight: CGFloat) -> UIImage {
        // Use exact target size in points - no screen scale multiplication
        // This ensures icons are always the size we specify (e.g., 30x50 points)
        let finalSize = CGSize(width: targetWidth, height: targetHeight)

        // Create high-quality scaled image using UIGraphicsImageRenderer
        // Use scale 1.0 to prevent automatic screen scale multiplication
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0 // Fixed scale prevents enlargement on high-DPI screens
        format.opaque = false

        let renderer = UIGraphicsImageRenderer(size: finalSize, format: format)
        let scaledImage = renderer.image { context in
            // Enable high-quality interpolation for smooth rendering
            context.cgContext.interpolationQuality = .high
            image.draw(in: CGRect(origin: .zero, size: finalSize))
        }

        print("📐 Icon scaled: original=\(image.size.width)x\(image.size.height) → final=\(scaledImage.size.width)x\(scaledImage.size.height) (target: \(targetWidth)x\(targetHeight))")

        return scaledImage
    }

    /**
     * Save image to disk cache
     */
    private func saveToDiskCache(image: UIImage, url: String, width: Int, height: Int) {
        let fileName = cacheFileName(url: url, width: width, height: height)
        let fileURL = diskCacheURL.appendingPathComponent(fileName)

        if let data = image.pngData() {
            try? data.write(to: fileURL)
        }
    }

    /**
     * Load image from disk cache
     */
    private func loadFromDiskCache(url: String, width: Int, height: Int) -> UIImage? {
        let fileName = cacheFileName(url: url, width: width, height: height)
        let fileURL = diskCacheURL.appendingPathComponent(fileName)

        guard FileManager.default.fileExists(atPath: fileURL.path) else {
            return nil
        }

        return UIImage(contentsOfFile: fileURL.path)
    }

    /**
     * Generate cache file name from URL and dimensions
     */
    private func cacheFileName(url: String, width: Int, height: Int) -> String {
        let urlHash = url.djb2hash
        return "vehicle_icon_\(urlHash)_\(width)x\(height).png"
    }

    /**
     * Clear old cache files (older than 7 days)
     */
    private func clearOldCache() {
        let fileManager = FileManager.default
        guard let files = try? fileManager.contentsOfDirectory(at: diskCacheURL, includingPropertiesForKeys: [.creationDateKey]) else {
            return
        }

        let sevenDaysAgo = Date().addingTimeInterval(-7 * 24 * 60 * 60)

        for file in files {
            if let attributes = try? fileManager.attributesOfItem(atPath: file.path),
               let creationDate = attributes[.creationDate] as? Date,
               creationDate < sevenDaysAgo {
                try? fileManager.removeItem(at: file)
            }
        }
    }
}

// MARK: - String Hashing Extension
extension String {
    /// DJB2 hash algorithm for fast string hashing
    var djb2hash: Int {
        let unicodeScalars = self.unicodeScalars.map { $0.value }
        return unicodeScalars.reduce(5381) {
            ($0 << 5) &+ $0 &+ Int($1)
        }
    }
}
