import Combine
import SwiftUI
import CoreLocation

@MainActor final class BusLocation: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    @Published var nearest: Int?
    @Published var point: BusPoint?
    private var active = false
    func start() {
        active = true
        manager.delegate = self
        manager.distanceFilter = 4
        locate()
    }
    func stop() { active = false; manager.stopUpdatingLocation(); point = nil; nearest = nil }
    private func locate() {
        guard active else { return }
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse: manager.startUpdatingLocation()
        default: nearest = nil; point = nil
        }
    }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { locate() }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) { nearest = nil; point = nil }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard active, let location = locations.last, location.horizontalAccuracy >= 0,
              abs(location.timestamp.timeIntervalSinceNow) < 60 else { return }
        let fix = location.coordinate
        // 仅在校内使用中心点的 WGS84 至 GCJ-02 偏移。
        let p = BusPoint(lat: fix.latitude-0.003170,lng: fix.longitude+0.005868)
        guard p.distance(busLoop[9]) < 3000 else { nearest = nil; point = nil; return }
        point = p
        nearest = busStops.keys.min { p.distance(busLoop[$0]) < p.distance(busLoop[$1]) }
    }
}
