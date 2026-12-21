import Foundation

struct CampusReleaseDiagnostic: Equatable, Sendable {
    let name: String
    let passed: Bool
    let detail: String
}

enum CampusReleaseDiagnostics {
    private static let refreshIdentifier = "com.campusbox.HUNAU.study"

    static func run(info: [String: Any] = Bundle.main.infoDictionary ?? [:]) -> [CampusReleaseDiagnostic] {
        let version = (info["CFBundleShortVersionString"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let build = (info["CFBundleVersion"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let identifiers = info["BGTaskSchedulerPermittedIdentifiers"] as? [String] ?? []
        let modes = info["UIBackgroundModes"] as? [String] ?? []
        let ats = (info["NSAppTransportSecurity"] as? [String: Any])?["NSAllowsArbitraryLoads"] as? Bool
        return [
            CampusReleaseDiagnostic(name: "marketing version", passed: !version.isEmpty, detail: version),
            CampusReleaseDiagnostic(name: "build number", passed: !build.isEmpty, detail: build),
            CampusReleaseDiagnostic(name: "background refresh identifier", passed: identifiers.contains(refreshIdentifier), detail: identifiers.joined(separator: ",")),
            CampusReleaseDiagnostic(name: "background fetch mode", passed: modes.contains("fetch"), detail: modes.joined(separator: ",")),
            CampusReleaseDiagnostic(name: "arbitrary network loads disabled", passed: ats == false, detail: ats == false ? "disabled" : "missing or enabled")
        ]
    }

    static var isReleaseReady: Bool { run().allSatisfy(\.passed) }
}
