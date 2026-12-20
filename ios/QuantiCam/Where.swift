import Combine
import CoreLocation

/// Where the phone is, for the location stamp. Runs only while the location stamp is on and the app is open.
final class Where: NSObject, ObservableObject, CLLocationManagerDelegate {
    static let shared = Where()

    @Published private(set) var place: Place?
    @Published private(set) var denied = false

    private let manager = CLLocationManager()
    private let geocoder = CLGeocoder()
    private var looked: CLLocation?
    private let lock = NSLock()
    private var latest: Place?

    /// The latest place, safe to read from the camera's video queue.
    var current: Place? { lock.lock(); defer { lock.unlock() }; return latest }

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = 5
    }

    func follow(_ on: Bool) {
        if ProcessInfo.processInfo.arguments.contains("-demo") {
            // The simulator tour shows a sample place.
            publish(on ? Place(lat: 40.74844, lon: -73.98566, address: "350 5th Ave, New York, NY") : nil)
            return
        }
        guard on else { manager.stopUpdatingLocation(); return }
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .denied, .restricted: denied = true
        default: denied = false; manager.startUpdatingLocation()
        }
    }

    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        denied = m.authorizationStatus == .denied || m.authorizationStatus == .restricted
        if m.authorizationStatus == .authorizedWhenInUse || m.authorizationStatus == .authorizedAlways, Prefs.shared.stamp.location { m.startUpdatingLocation() }
    }

    func locationManager(_ m: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let l = locations.last else { return }
        let near = looked.map { $0.distance(from: l) < 40 } ?? false
        publish(Place(lat: l.coordinate.latitude, lon: l.coordinate.longitude, address: near ? place?.address : nil))
        if !near && !geocoder.isGeocoding {
            looked = l
            geocoder.reverseGeocodeLocation(l) { [weak self] marks, _ in
                guard let self, let p = marks?.first else { return }
                let street = [p.subThoroughfare, p.thoroughfare].compactMap { $0 }.joined(separator: " ")
                let line = [street.isEmpty ? nil : street, p.locality ?? p.subAdministrativeArea, p.administrativeArea].compactMap { $0 }.joined(separator: ", ")
                if !line.isEmpty, var now = self.place { now.address = line; self.publish(now) }
            }
        }
    }

    func locationManager(_ m: CLLocationManager, didFailWithError error: Error) {}

    private func publish(_ p: Place?) {
        lock.lock(); latest = p; lock.unlock()
        DispatchQueue.main.async { self.place = p }
    }
}
