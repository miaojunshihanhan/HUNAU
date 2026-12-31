import Foundation

/// Actor backed session and cookie jar. It mirrors OkHttp's CookieJar semantics
/// and keeps all mutable authentication state on one isolation domain.
public actor CampusSession {
    public let account: String
    private var cookies: [CampusCookie]
    public private(set) var home: URL?
    public private(set) var holder: CampusCardHolder
    public private(set) var generation: UInt64 = 0

    public init(account: String, snapshot: CampusSessionSnapshot? = nil) {
        self.account = account
        self.cookies = snapshot?.cookies ?? []
        self.home = snapshot?.home
        self.holder = snapshot?.holder ?? .init()
    }

    public func snapshot() -> CampusSessionSnapshot {
        CampusSessionSnapshot(account: account, cookies: liveCookies(), home: home, holder: holder)
    }

    public func cookieHeader(for url: URL) -> String? {
        let values = liveCookies().filter { $0.matches(url) }.map { "\($0.name)=\($0.value)" }
        return values.isEmpty ? nil : values.joined(separator: "; ")
    }

    func mergeCookies(from response: HTTPURLResponse, for url: URL, generation expected: UInt64) -> Bool {
        guard generation == expected else { return false }
        mergeCookies(from: response, for: url)
        return true
    }

    public func mergeCookies(from response: HTTPURLResponse, for url: URL) {
        let headers = response.allHeaderFields.reduce(into: [String: String]()) { result, item in
            guard let key = item.key as? String, let value = item.value as? String else { return }
            result[key] = value
        }
        let parsed = HTTPCookie.cookies(withResponseHeaderFields: headers, for: url)
        for cookie in parsed {
            let rawDomain = cookie.domain.lowercased()
            let hostOnly = !rawDomain.hasPrefix(".")
            let domain = rawDomain.hasPrefix(".") ? String(rawDomain.dropFirst()) : rawDomain
            let item = CampusCookie(name: cookie.name, value: cookie.value, domain: domain,
                                    path: cookie.path, expiresAt: cookie.expiresDate,
                                    hostOnly: hostOnly, secure: cookie.isSecure,
                                    httpOnly: cookie.isHTTPOnly)
            cookies.removeAll { $0.name == item.name && $0.domain == item.domain && $0.path == item.path }
            if !item.isExpired { cookies.append(item) }
        }
    }

    public func setHome(_ url: URL?) { home = url }

    public func updateHolder(_ value: CampusCardHolder) { holder = value }

    /// Replaces expired authentication cookies while preserving the object
    /// referenced by feature modules. A renewed session invalidates data that
    /// was tied to the previous authentication generation.
    public func replaceAuthentication(from other: CampusSession) async {
        let renewed = await other.snapshot()
        cookies = renewed.cookies
        home = renewed.home
        holder = .init()
        generation &+= 1
    }

    private var studentTask: Task<Void, Error>?
    private var studentVersion: UInt64 = 0
    var studentRevision: UInt64 { studentVersion }

    func recoverStudent(_ expected: UInt64, login: @escaping @Sendable () async throws -> Void) async throws {
        guard expected == studentVersion else { return }
        if let studentTask { return try await studentTask.value }
        cookies.removeAll { $0.domain == "xgxt.hunau.edu.cn" }
        let task = Task { try await login() }
        studentTask = task
        defer { studentTask = nil }
        try await task.value
        studentVersion &+= 1
    }

    public func clearRepairCookies() {
        cookies.removeAll { $0.domain == "bxpt.hunau.edu.cn" || $0.domain.hasSuffix(".bxpt.hunau.edu.cn") }
    }

    public func clearDesktopCookies() {
        cookies.removeAll { cookie in
            ["webvpn.hunau.edu.cn", "jwxt.hunau.edu.cn"].contains(where: {
                cookie.domain == $0 || cookie.domain.hasSuffix("." + $0)
            })
        }
    }

    private func liveCookies() -> [CampusCookie] {
        cookies.filter { !$0.isExpired }
    }
}
