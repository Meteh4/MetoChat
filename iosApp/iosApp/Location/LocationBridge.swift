import CoreLocation
import Shared

/// Swift implementation of the Kotlin `IosLocationBridge` (see `:shared` iosMain): one-shot
/// positions from Core Location for location messages.
///
/// Asks for "when in use" authorization on the first request (`NSLocationWhenInUseUsageDescription`
/// in Info.plist). Created on the main thread, so the delegate also reports on the main thread.
final class LocationBridge: NSObject, IosLocationBridge, CLLocationManagerDelegate {

    private let manager = CLLocationManager()

    /// Requests waiting for a position; all of them get the next answer.
    private var pending: [IosLocationCallback] = []

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    func requestCurrentLocation(callback: IosLocationCallback) {
        pending.append(callback)
        continueWithAuthorization()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard !pending.isEmpty else { return }
        continueWithAuthorization()
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let location = locations.last else { return }
        finish { $0.onLocation(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude) }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if let locationError = error as? CLError {
            switch locationError.code {
            case .locationUnknown:
                // Temporary: Core Location keeps trying and reports again.
                return
            case .denied:
                finish { $0.onPermissionDenied() }
                return
            default:
                break
            }
        }
        finish { $0.onError(message: error.localizedDescription) }
    }

    private func continueWithAuthorization() {
        switch manager.authorizationStatus {
        case .notDetermined:
            // The answer arrives in locationManagerDidChangeAuthorization.
            manager.requestWhenInUseAuthorization()
        case .denied, .restricted:
            finish { $0.onPermissionDenied() }
        default:
            manager.requestLocation()
        }
    }

    private func finish(_ deliver: (IosLocationCallback) -> Void) {
        let callbacks = pending
        pending.removeAll()
        callbacks.forEach(deliver)
    }
}
