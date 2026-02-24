import Foundation
import UIKit
import GoogleMapsUtils

class SmallClusterIconGenerator: NSObject, GMUClusterIconGenerator {
  // Generate a compact circular cluster icon with a count badge.
  // Sizes are in points; scale is handled by UIGraphics context.
  func icon(forSize size: UInt) -> UIImage {
    // Use a compact base diameter (in points) - reduced from 64 to 56
    let baseDiameter: CGFloat = 56
    let canvasSize = CGSize(width: baseDiameter, height: baseDiameter)

    UIGraphicsBeginImageContextWithOptions(canvasSize, false, 0)
    guard let ctx = UIGraphicsGetCurrentContext() else { return UIImage() }

    let rect = CGRect(origin: .zero, size: canvasSize)
    let center = CGPoint(x: rect.midX, y: rect.midY)
    let radius = min(rect.width, rect.height) / 2.0

    // Background circle (#313131)
    ctx.setFillColor(UIColor(white: 0.19, alpha: 1.0).cgColor)
    ctx.addArc(center: center, radius: radius, startAngle: 0, endAngle: CGFloat.pi * 2, clockwise: false)
    ctx.fillPath()

    // Load and draw actual car icon image instead of simple shape
    let carIconSize: CGFloat = radius * 1.4 // Size for the car icon (70% of diameter)
    if let carIcon = loadCarMarkerImage() {
      let carRect = CGRect(
        x: center.x - carIconSize / 2,
        y: center.y - carIconSize / 2,
        width: carIconSize,
        height: carIconSize
      )
      carIcon.draw(in: carRect)
    } else {
      // Fallback: draw a better car shape if image not found
      drawFallbackCarIcon(ctx: ctx, center: center, size: radius * 0.7)
    }

    // Count badge (yellow) at top-right
    let badgeRadius = radius * 0.4
    let badgeCenter = CGPoint(x: center.x + radius * 0.6, y: center.y - radius * 0.6)
    ctx.setFillColor(UIColor(red: 1.0, green: 0.84, blue: 0.0, alpha: 1.0).cgColor)
    ctx.addArc(center: badgeCenter, radius: badgeRadius, startAngle: 0, endAngle: CGFloat.pi * 2, clockwise: false)
    ctx.fillPath()
    ctx.setStrokeColor(UIColor.black.cgColor)
    ctx.setLineWidth(1)
    ctx.addArc(center: badgeCenter, radius: badgeRadius, startAngle: 0, endAngle: CGFloat.pi * 2, clockwise: false)
    ctx.strokePath()

    // Draw count text with dynamic font size based on digit count
    let countText = String(size)
    let paragraph = NSMutableParagraphStyle()
    paragraph.alignment = .center

    // Adjust font size based on number of digits
    let digitCount = countText.count
    let baseFontSize = badgeRadius * 0.8
    let fontSize: CGFloat
    switch digitCount {
    case 1...2:
      fontSize = max(14, baseFontSize) // Normal size for 1-2 digits
    case 3:
      fontSize = max(11, baseFontSize * 0.7) // Smaller for 3 digits
    default:
      fontSize = max(9, baseFontSize * 0.55) // Even smaller for 4+ digits
    }

    let font = UIFont.boldSystemFont(ofSize: fontSize)
    let attrs: [NSAttributedString.Key: Any] = [
      .font: font,
      .foregroundColor: UIColor.black,
      .paragraphStyle: paragraph
    ]
    let textHeight = font.lineHeight
    let textRect = CGRect(x: badgeCenter.x - badgeRadius, y: badgeCenter.y - textHeight / 2, width: badgeRadius * 2, height: textHeight)
    (countText as NSString).draw(in: textRect, withAttributes: attrs)

    let image = UIGraphicsGetImageFromCurrentImageContext() ?? UIImage()
    UIGraphicsEndImageContext()
    return image
  }
  
  // Load car marker image from bundle
  private func loadCarMarkerImage() -> UIImage? {
    // Try different methods to load the car marker
    if let image = UIImage(named: "car_marker") {
      return image
    }
    
    // Try loading from specific bundle
    let bundle = Bundle(for: type(of: self))
    if let image = UIImage(named: "car_marker", in: bundle, compatibleWith: nil) {
      return image
    }
    
    // Try loading PNG files directly
    if let resourcePath = bundle.path(forResource: "car_marker", ofType: "png"),
       let image = UIImage(contentsOfFile: resourcePath) {
      return image
    }
    
    return nil
  }
  
  // Draw a better fallback car icon with more detail
  private func drawFallbackCarIcon(ctx: CGContext, center: CGPoint, size: CGFloat) {
    ctx.saveGState()
    
    // Car body (main rectangle)
    let bodyWidth = size
    let bodyHeight = size * 0.5
    let bodyRect = CGRect(
      x: center.x - bodyWidth / 2,
      y: center.y - bodyHeight / 2,
      width: bodyWidth,
      height: bodyHeight
    )
    
    let bodyPath = UIBezierPath(roundedRect: bodyRect, cornerRadius: size * 0.08)
    ctx.setFillColor(UIColor.white.cgColor)
    bodyPath.fill()
    
    // Car cabin (top rectangle)
    let cabinWidth = size * 0.6
    let cabinHeight = size * 0.35
    let cabinRect = CGRect(
      x: center.x - cabinWidth / 2,
      y: center.y - bodyHeight / 2 - cabinHeight * 0.7,
      width: cabinWidth,
      height: cabinHeight
    )
    
    let cabinPath = UIBezierPath(roundedRect: cabinRect, cornerRadius: size * 0.06)
    ctx.setFillColor(UIColor.white.cgColor)
    cabinPath.fill()
    
    // Wheels (circles)
    let wheelRadius = size * 0.12
    let wheelY = center.y + bodyHeight / 2 - wheelRadius / 2
    
    // Left wheel
    ctx.addArc(
      center: CGPoint(x: center.x - bodyWidth / 3, y: wheelY),
      radius: wheelRadius,
      startAngle: 0,
      endAngle: CGFloat.pi * 2,
      clockwise: false
    )
    ctx.setFillColor(UIColor.white.cgColor)
    ctx.fillPath()
    
    // Right wheel
    ctx.addArc(
      center: CGPoint(x: center.x + bodyWidth / 3, y: wheelY),
      radius: wheelRadius,
      startAngle: 0,
      endAngle: CGFloat.pi * 2,
      clockwise: false
    )
    ctx.setFillColor(UIColor.white.cgColor)
    ctx.fillPath()
    
    ctx.restoreGState()
  }
}


