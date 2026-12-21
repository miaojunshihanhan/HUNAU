import AVFoundation
import Photos
import UserNotifications
import UIKit

enum CampusPermission: String, CaseIterable, Sendable {
    case notifications
    case camera
    case photoLibrary
}

enum CampusPermissionStatus: Equatable, Sendable {
    case notDetermined
    case denied
    case restricted
    case authorized
    case limited
}

@MainActor
final class CampusSystemPermissions {
    static let shared = CampusSystemPermissions()

    private init() {}

    func status(for permission: CampusPermission) async -> CampusPermissionStatus {
        switch permission {
        case .notifications:
            let value = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
            switch value {
            case .notDetermined: return .notDetermined
            case .denied: return .denied
            case .provisional, .authorized, .ephemeral: return .authorized
            @unknown default: return .denied
            }
        case .camera:
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .notDetermined: return .notDetermined
            case .denied: return .denied
            case .restricted: return .restricted
            case .authorized: return .authorized
            @unknown default: return .denied
            }
        case .photoLibrary:
            switch PHPhotoLibrary.authorizationStatus(for: .readWrite) {
            case .notDetermined: return .notDetermined
            case .denied: return .denied
            case .restricted: return .restricted
            case .authorized: return .authorized
            case .limited: return .limited
            @unknown default: return .denied
            }
        }
    }

    @discardableResult
    func request(_ permission: CampusPermission) async -> CampusPermissionStatus {
        switch permission {
        case .notifications:
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
        case .camera:
            _ = await AVCaptureDevice.requestAccess(for: .video)
        case .photoLibrary:
            _ = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        }
        return await status(for: permission)
    }

    func openSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }
}
