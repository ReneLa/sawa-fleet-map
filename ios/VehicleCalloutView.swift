import UIKit
import GoogleMaps
import CoreLocation

/**
 * Custom callout view for vehicle markers on iOS
 * Displays vehicle name, status, and address with animations
 */
class VehicleCalloutView: UIView {
    
    // MARK: - Constants
    private struct Constants {
        static let calloutPadding: CGFloat = 12 // 3px * 4 (dp to px conversion)
        static let calloutRadius: CGFloat = 60 // 15px * 4 (dp to px conversion)
        static let calloutGap: CGFloat = 4 // 1px * 4 (dp to px conversion)
        static let maxAddressLines = 2
        static let animationDuration: TimeInterval = 0.3
    }
    
    // MARK: - Properties
    private var currentCallout: UIView?
    private var currentMarker: GMSMarker?
    private weak var mapView: GMSMapView?
    
    // MARK: - Initialization
    init(mapView: GMSMapView) {
        self.mapView = mapView
        super.init(frame: .zero)
    }
    
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
    
    // MARK: - Public Methods
    
    /**
     * Show callout for a vehicle marker
     */
    func showCallout(for marker: GMSMarker, vehicle: [String: Any]) {
        // Hide any existing callout first
        hideCallout()
        
        // Create callout view
        let calloutView = createCalloutView(for: vehicle)
        
        // Position callout above marker
        positionCalloutAboveMarker(calloutView, marker: marker)
        
        // Add to map
        mapView?.addSubview(calloutView)
        
        // Animate in
        animateCalloutIn(calloutView)
        
        // Store reference
        currentCallout = calloutView
        currentMarker = marker
        
        print("✅ iOS Callout shown for vehicle: \(vehicle["name"] ?? "Unknown")")
    }
    
    /**
     * Hide current callout with animation
     */
    func hideCallout() {
        guard let callout = currentCallout else { return }
        
        animateCalloutOut(callout) { [weak self] in
            callout.removeFromSuperview()
            self?.currentCallout = nil
            self?.currentMarker = nil
            print("✅ iOS Callout hidden")
        }
    }
    
    /**
     * Check if callout is visible for a specific marker
     */
    func isCalloutVisible(for marker: GMSMarker) -> Bool {
        return currentMarker == marker && currentCallout != nil
    }
    
    // MARK: - Private Methods
    
    /**
     * Create the callout view with vehicle details
     */
    private func createCalloutView(for vehicle: [String: Any]) -> UIView {
        // Main container with card styling
        let cardView = UIView()
        cardView.backgroundColor = UIColor.white
        cardView.layer.cornerRadius = Constants.calloutRadius
        cardView.layer.shadowColor = UIColor.black.cgColor
        cardView.layer.shadowOffset = CGSize(width: 0, height: 2)
        cardView.layer.shadowOpacity = 0.1
        cardView.layer.shadowRadius = 4
        
        // Content container with flex column layout
        let contentStack = UIStackView()
        contentStack.axis = .vertical
        contentStack.alignment = .center
        contentStack.distribution = .fill
        contentStack.spacing = Constants.calloutGap
        contentStack.translatesAutoresizingMaskIntoConstraints = false
        
        // Vehicle name
        let nameLabel = UILabel()
        nameLabel.text = vehicle["name"] as? String ?? "Unknown Vehicle"
        nameLabel.font = UIFont.systemFont(ofSize: 16, weight: .medium)
        nameLabel.textColor = UIColor.black
        nameLabel.textAlignment = .center
        nameLabel.numberOfLines = 1
        nameLabel.lineBreakMode = .byTruncatingTail
        
        // Status with color indicator
        let statusStack = UIStackView()
        statusStack.axis = .horizontal
        statusStack.alignment = .center
        statusStack.spacing = 8
        
        let statusIndicator = UIView()
        statusIndicator.backgroundColor = getStatusColor(for: vehicle["status"] as? String ?? "active")
        statusIndicator.layer.cornerRadius = 4
        statusIndicator.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            statusIndicator.widthAnchor.constraint(equalToConstant: 8),
            statusIndicator.heightAnchor.constraint(equalToConstant: 8)
        ])
        
        let statusLabel = UILabel()
        statusLabel.text = (vehicle["status"] as? String ?? "active").capitalized
        statusLabel.font = UIFont.systemFont(ofSize: 14, weight: .medium)
        statusLabel.textColor = getStatusColor(for: vehicle["status"] as? String ?? "active")
        statusLabel.textAlignment = .center
        
        statusStack.addArrangedSubview(statusIndicator)
        statusStack.addArrangedSubview(statusLabel)
        
        // Address (initially loading)
        let addressLabel = UILabel()
        addressLabel.text = "Loading address..."
        addressLabel.font = UIFont.systemFont(ofSize: 12)
        addressLabel.textColor = UIColor.gray
        addressLabel.textAlignment = .center
        addressLabel.numberOfLines = Constants.maxAddressLines
        addressLabel.lineBreakMode = .byTruncatingTail
        
        // Add views to content stack
        contentStack.addArrangedSubview(nameLabel)
        contentStack.addArrangedSubview(statusStack)
        contentStack.addArrangedSubview(addressLabel)
        
        // Add content to card
        cardView.addSubview(contentStack)
        
        // Setup constraints
        NSLayoutConstraint.activate([
            contentStack.topAnchor.constraint(equalTo: cardView.topAnchor, constant: Constants.calloutPadding),
            contentStack.leadingAnchor.constraint(equalTo: cardView.leadingAnchor, constant: Constants.calloutPadding),
            contentStack.trailingAnchor.constraint(equalTo: cardView.trailingAnchor, constant: -Constants.calloutPadding),
            contentStack.bottomAnchor.constraint(equalTo: cardView.bottomAnchor, constant: -Constants.calloutPadding)
        ])
        
        // Load address asynchronously
        loadAddressForVehicle(vehicle, addressLabel: addressLabel)
        
        return cardView
    }
    
    /**
     * Get status color
     */
    private func getStatusColor(for status: String) -> UIColor {
        switch status.lowercased() {
        case "active":
            return UIColor(red: 0.063, green: 0.725, blue: 0.506, alpha: 1.0) // #10B981
        case "idle":
            return UIColor(red: 0.961, green: 0.620, blue: 0.043, alpha: 1.0) // #F59E0B
        case "offline":
            return UIColor(red: 0.937, green: 0.267, blue: 0.267, alpha: 1.0) // #EF4444
        default:
            return UIColor(red: 0.063, green: 0.725, blue: 0.506, alpha: 1.0) // Default to active
        }
    }
    
    /**
     * Load address for vehicle using coordinates
     */
    private func loadAddressForVehicle(_ vehicle: [String: Any], addressLabel: UILabel) {
        DispatchQueue.global(qos: .userInitiated).async {
            // For now, use coordinates as address
            // TODO: Implement Google Places API integration
            let lat = vehicle["latitude"] as? Double ?? 0.0
            let lng = vehicle["longitude"] as? Double ?? 0.0
            let address = String(format: "Lat: %.4f, Lng: %.4f", lat, lng)
            
            DispatchQueue.main.async {
                addressLabel.text = address
                addressLabel.textColor = UIColor.black
            }
        }
    }
    
    /**
     * Position callout above marker
     */
    private func positionCalloutAboveMarker(_ calloutView: UIView, marker: GMSMarker) {
        guard let mapView = mapView else { return }
        
        // Get marker position on screen
        let markerPosition = mapView.projection.point(for: marker.position)
        
        // Position callout above marker
        calloutView.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            calloutView.centerXAnchor.constraint(equalTo: mapView.leadingAnchor, constant: markerPosition.x),
            calloutView.bottomAnchor.constraint(equalTo: mapView.topAnchor, constant: markerPosition.y - 20) // 20px gap above marker
        ])
    }
    
    /**
     * Animate callout in with FadeInDown animation
     */
    private func animateCalloutIn(_ calloutView: UIView) {
        calloutView.alpha = 0
        calloutView.transform = CGAffineTransform(translationX: 0, y: -50)
        
        UIView.animate(withDuration: Constants.animationDuration, delay: 0, options: .curveEaseOut) {
            calloutView.alpha = 1
            calloutView.transform = .identity
        }
    }
    
    /**
     * Animate callout out with FadeOutDown animation
     */
    private func animateCalloutOut(_ calloutView: UIView, completion: @escaping () -> Void) {
        UIView.animate(withDuration: Constants.animationDuration, delay: 0, options: .curveEaseIn, animations: {
            calloutView.alpha = 0
            calloutView.transform = CGAffineTransform(translationX: 0, y: 50)
        }) { _ in
            completion()
        }
    }
    
    /**
     * Clean up resources
     */
    func cleanup() {
        hideCallout()
    }
}
