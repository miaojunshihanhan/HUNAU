import Foundation
import Security

nonisolated public protocol CampusSessionPersistence: AnyObject, Sendable {
    func load() throws -> CampusSessionSnapshot?
    func save(_ snapshot: CampusSessionSnapshot) throws
    func remove() throws
}

nonisolated public protocol CampusCredentialsPersistence: AnyObject, Sendable {
    func load() throws -> CampusCredentials?
    func save(_ credentials: CampusCredentials) throws
    func remove() throws
}

nonisolated public struct CampusCredentials: Codable, Equatable, Sendable {
    public let username: String
    public let password: String

    public init(username: String, password: String) {
        self.username = username
        self.password = password
    }
}

nonisolated public final class KeychainCampusSessionPersistence: CampusSessionPersistence, @unchecked Sendable {
    private let service: String
    private let account: String

    public init(service: String = "com.campusbox.HUNAU", account: String = "active-session") {
        self.service = service
        self.account = account
    }

    public func load() throws -> CampusSessionSnapshot? {
        var query = baseQuery()
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var output: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &output)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = output as? Data else { throw CampusError.storage(reason: "无法读取安全会话") }
        do { return try JSONDecoder().decode(CampusSessionSnapshot.self, from: data) }
        catch { throw CampusError.storage(reason: "安全会话格式无效") }
    }

    public func save(_ snapshot: CampusSessionSnapshot) throws {
        let data: Data
        do { data = try JSONEncoder().encode(snapshot) }
        catch { throw CampusError.storage(reason: "无法编码安全会话") }
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]
        let status = SecItemUpdate(baseQuery() as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var add = baseQuery()
            attributes.forEach { add[$0.key] = $0.value }
            guard SecItemAdd(add as CFDictionary, nil) == errSecSuccess else { throw CampusError.storage(reason: "无法保存安全会话") }
        } else if status != errSecSuccess {
            throw CampusError.storage(reason: "无法保存安全会话")
        }
    }

    public func remove() throws {
        let status = SecItemDelete(baseQuery() as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw CampusError.storage(reason: "无法删除安全会话") }
    }

    private func baseQuery() -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }
}

nonisolated public final class KeychainCampusCredentialsPersistence: CampusCredentialsPersistence, @unchecked Sendable {
    private let service: String
    private let account: String

    public init(service: String = "com.campusbox.HUNAU", account: String = "reauth-credentials") {
        self.service = service
        self.account = account
    }

    public func load() throws -> CampusCredentials? {
        var query = baseQuery()
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var output: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &output)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = output as? Data else {
            throw CampusError.storage(reason: "无法读取认证凭据")
        }
        do { return try JSONDecoder().decode(CampusCredentials.self, from: data) }
        catch { throw CampusError.storage(reason: "认证凭据格式无效") }
    }

    public func save(_ credentials: CampusCredentials) throws {
        let data: Data
        do { data = try JSONEncoder().encode(credentials) }
        catch { throw CampusError.storage(reason: "无法编码认证凭据") }
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]
        let status = SecItemUpdate(baseQuery() as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var add = baseQuery()
            attributes.forEach { add[$0.key] = $0.value }
            guard SecItemAdd(add as CFDictionary, nil) == errSecSuccess else {
                throw CampusError.storage(reason: "无法保存认证凭据")
            }
        } else if status != errSecSuccess {
            throw CampusError.storage(reason: "无法保存认证凭据")
        }
    }

    public func remove() throws {
        let status = SecItemDelete(baseQuery() as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw CampusError.storage(reason: "无法删除认证凭据")
        }
    }

    private func baseQuery() -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }
}

public actor CampusSessionCoordinator {
    public private(set) var current: CampusSession?
    public private(set) var generation: UInt64 = 0
    private let persistence: CampusSessionPersistence
    private let credentialsPersistence: CampusCredentialsPersistence
    private let authenticator: CampusAuthenticator
    private var credentials: CampusCredentials?
    private var reauthenticationTask: Task<Void, Error>?

    public init(
        persistence: CampusSessionPersistence = KeychainCampusSessionPersistence(),
        credentialsPersistence: CampusCredentialsPersistence = KeychainCampusCredentialsPersistence(),
        authenticator: CampusAuthenticator? = nil
    ) {
        self.persistence = persistence
        self.credentialsPersistence = credentialsPersistence
        self.authenticator = authenticator ?? CampusAuthenticator()
    }

    public func restore() throws -> CampusSession? {
        guard let snapshot = try persistence.load() else { return nil }
        credentials = try credentialsPersistence.load()
        let session = CampusSession(account: snapshot.account, snapshot: snapshot)
        current = session
        return session
    }

    public func bind(account: String, cookies: [CampusCookie] = []) throws -> CampusSession {
        let session = CampusSession(account: account, snapshot: CampusSessionSnapshot(account: account, cookies: cookies))
        try persistence.save(CampusSessionSnapshot(account: account, cookies: cookies))
        if credentials?.username != account {
            credentials = nil
            try credentialsPersistence.remove()
        }
        reauthenticationTask?.cancel()
        reauthenticationTask = nil
        generation &+= 1
        current = session
        return session
    }

    public func bind(_ session: CampusSession?, password: String? = nil) async throws {
        if let session {
            if let password {
                let saved = CampusCredentials(username: session.account, password: password)
                credentials = saved
                try credentialsPersistence.save(saved)
            } else if credentials?.username != session.account {
                credentials = nil
                try credentialsPersistence.remove()
            }
            try persistence.save(await session.snapshot())
        } else {
            credentials = nil
            try persistence.remove()
            try credentialsPersistence.remove()
        }
        reauthenticationTask?.cancel()
        reauthenticationTask = nil
        generation &+= 1
        current = session
    }

    public func saveSession() async throws {
        guard let current else { return }
        let snapshot = await current.snapshot()
        guard self.current === current else { return }
        try persistence.save(snapshot)
    }

    public func login(account: String, password: String) async throws -> CampusSession {
        let session = try await authenticator.login(account: account, password: password)
        try await bind(session, password: password)
        return session
    }

    /// Coalesces concurrent renewals so one expired session produces one real
    /// CAS login and one in-place cookie replacement.
    public func reauthenticate() async throws {
        if let reauthenticationTask {
            try await reauthenticationTask.value
            return
        }
        guard let active = current, let credentials, credentials.username == active.account else { throw CampusError.sessionExpired }
        let task = Task { [authenticator] in
            let renewed = try await authenticator.login(account: credentials.username, password: credentials.password)
            try await self.completeReauthentication(active: active, renewed: renewed)
        }
        reauthenticationTask = task
        let version = generation
        defer { if version == generation { reauthenticationTask = nil } }
        try await task.value
    }

    private func completeReauthentication(active: CampusSession, renewed: CampusSession) async throws {
        try Task.checkCancellation()
        guard current === active, renewed.account == active.account else { throw CampusError.sessionExpired }
        await active.replaceAuthentication(from: renewed)
        try await saveSession()
    }
}
