import Foundation

/// Shared endpoint and storage constants copied from the Android session layer.
nonisolated public enum CampusEndpoint {
    public static let ssoHost = "sso.hunau.edu.cn"
    public static let cardHost = "fin-serv.hunau.edu.cn"
    public static let portalHost = "portal.hunau.edu.cn"
    public static let allowedHosts: Set<String> = [
        ssoHost, "xgxt.hunau.edu.cn", portalHost, cardHost,
        "bxpt.hunau.edu.cn", "auth.chaoxing.com",
        "passport2.chaoxing.com", "passport2-api.chaoxing.com"
    ]
}

nonisolated public struct CampusCookie: Codable, Hashable, Sendable {
    public let name: String
    public let value: String
    public let domain: String
    public let path: String
    public let expiresAt: Date?
    public let hostOnly: Bool
    public let secure: Bool
    public let httpOnly: Bool

    public init(name: String, value: String, domain: String, path: String = "/",
                expiresAt: Date? = nil, hostOnly: Bool = false,
                secure: Bool = false, httpOnly: Bool = false) {
        self.name = name
        self.value = value
        self.domain = domain.lowercased()
        self.path = path.isEmpty ? "/" : path
        self.expiresAt = expiresAt
        self.hostOnly = hostOnly
        self.secure = secure
        self.httpOnly = httpOnly
    }

    public var isExpired: Bool {
        guard let expiresAt else { return false }
        return expiresAt <= Date()
    }

    public func matches(_ url: URL) -> Bool {
        guard !isExpired, let host = url.host?.lowercased() else { return false }
        let domainMatches = hostOnly ? host == domain : (host == domain || host.hasSuffix("." + domain))
        let requestPath = url.path.isEmpty ? "/" : url.path
        let pathMatches = requestPath == path || requestPath.hasPrefix(path.hasSuffix("/") ? path : path + "/")
        return domainMatches && pathMatches && (!secure || url.scheme?.lowercased() == "https")
    }
}

nonisolated public struct CampusCardHolder: Codable, Equatable, Sendable {
    public var name: String?
    public var studentNumber: String?

    public init(name: String? = nil, studentNumber: String? = nil) {
        self.name = name
        self.studentNumber = studentNumber
    }
}

nonisolated public struct CampusSessionSnapshot: Codable, Equatable, Sendable {
    public var account: String
    public var cookies: [CampusCookie]
    public var home: URL?
    public var holder: CampusCardHolder

    public init(account: String, cookies: [CampusCookie] = [], home: URL? = nil,
                holder: CampusCardHolder = .init()) {
        self.account = account
        self.cookies = cookies
        self.home = home
        self.holder = holder
    }
}

nonisolated public struct CampusScheduleCache: Codable, Equatable, Sendable {
    public var value: String
    public var importedAt: String

    public init(value: String, importedAt: String) {
        self.value = value
        self.importedAt = importedAt
    }
}
