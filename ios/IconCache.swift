import Foundation
import UIKit

final class IconCache {
  static let shared = IconCache()
  private var cache: [String: UIImage] = [:]
  private init() {}

  func carIcon(status: String, size: CGFloat) -> UIImage? {
    let key = "car_\(status.uppercased())_\(Int(size))"
    if let cached = cache[key] { return cached }

    let iconName: String
    switch status.uppercased() {
    case "ACTIVE": iconName = "car_active"
    case "OFFLINE": iconName = "car_offline"
    case "IDLE", "STOPPED": iconName = "car_stop"
    default: iconName = "car_active"
    }

    // Load image from bundle(s)
    var image: UIImage?
    if let img = UIImage(named: iconName) {
      image = img
    } else {
      let bundle = Bundle.main
      if let path = bundle.path(forResource: iconName, ofType: "png"), let img = UIImage(contentsOfFile: path) {
        image = img
      }
      if image == nil {
        let clsBundle = Bundle(for: DummyClass.self)
        if let img = UIImage(named: iconName, in: clsBundle, compatibleWith: nil) {
          image = img
        }
      }
    }

    guard let base = image else { return nil }

    // Scale proportionally
    let aspect = base.size.width / base.size.height
    let newSize: CGSize = aspect > 1 ? CGSize(width: size, height: size / aspect) : CGSize(width: size * aspect, height: size)
    let renderer = UIGraphicsImageRenderer(size: newSize)
    let scaled = renderer.image { _ in base.draw(in: CGRect(origin: .zero, size: newSize)) }
    cache[key] = scaled
    return scaled
  }
}

private final class DummyClass {}


