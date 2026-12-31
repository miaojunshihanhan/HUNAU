import Foundation

nonisolated public protocol CampusLocalStoreProtocol: AnyObject, Sendable {
    func setting(_ id: String) -> String?
    func setSetting(_ id: String, value: String)
    func room(account: String) -> String?
    func saveRoom(account: String, value: String)
    func device(account: String) -> String?
    func saveDevice(account: String, code: String)
    func schedule(account: String) -> CampusScheduleCache?
    func saveSchedule(account: String, value: String, importedAt: String)
}

/// Non-sensitive state is account scoped and kept out of the Keychain session.
nonisolated public final class UserDefaultsCampusLocalStore: CampusLocalStoreProtocol, @unchecked Sendable {
    private let defaults: UserDefaults
    private let prefix: String

    public init(defaults: UserDefaults = .standard, prefix: String = "campus") {
        self.defaults = defaults
        self.prefix = prefix
    }

    public func setting(_ id: String) -> String? { defaults.string(forKey: key("setting", id)) }
    public func setSetting(_ id: String, value: String) { defaults.set(value, forKey: key("setting", id)) }
    public func room(account: String) -> String? { defaults.string(forKey: key("room", account)) }
    public func saveRoom(account: String, value: String) { defaults.set(value, forKey: key("room", account)) }
    public func device(account: String) -> String? { defaults.string(forKey: key("device", account)) }
    public func saveDevice(account: String, code: String) { defaults.set(code, forKey: key("device", account)) }

    public func schedule(account: String) -> CampusScheduleCache? {
        guard let value = defaults.string(forKey: key("schedule.value", account)) else { return nil }
        return CampusScheduleCache(value: value, importedAt: defaults.string(forKey: key("schedule.imported", account)) ?? "")
    }

    public func saveSchedule(account: String, value: String, importedAt: String) {
        defaults.set(value, forKey: key("schedule.value", account))
        defaults.set(importedAt, forKey: key("schedule.imported", account))
    }

    private func key(_ category: String, _ id: String) -> String {
        "\(prefix).\(category).\(id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? id)"
    }
}
