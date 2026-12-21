import Foundation

typealias CampusJSON = [String: Any]

nonisolated extension Dictionary where Key == String, Value == Any {
    func field(_ keys: String...) -> String {
        for key in keys {
            guard let raw = self[key], !(raw is NSNull) else { continue }
            let value = String(describing: raw).trimmingCharacters(in: .whitespacesAndNewlines)
            if !value.isEmpty { return value }
        }
        return ""
    }
    func integer(_ key: String) -> Int { Int(field(key)) ?? 0 }
}

nonisolated extension String {
    var queryValue: String {
        addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-._~"))) ?? ""
    }
    func captures(_ pattern: String) -> [[String]] {
        guard let expression = try? NSRegularExpression(pattern: pattern) else { return [] }
        return expression.matches(in: self, range: NSRange(startIndex..<endIndex, in: self)).map { match in
            (0..<match.numberOfRanges).map { i in
                Range(match.range(at: i), in: self).map { String(self[$0]) } ?? ""
            }
        }
    }
    func or(_ other: String) -> String { isEmpty ? other : self }
    func object() throws -> CampusJSON {
        guard let object = try JSONSerialization.jsonObject(with: Data(utf8)) as? CampusJSON else {
            throw CampusError.invalidResponse
        }
        return object
    }
}

nonisolated extension URL {
    func parameter(_ name: String) -> String? {
        URLComponents(url: self, resolvingAgainstBaseURL: true)?.queryItems?.first { $0.name == name }?.value
    }
}

nonisolated struct ServiceClient: Sendable {
    let session: CampusSession
    let coordinator: CampusSessionCoordinator
    let transport: CampusHTTPTransport

    func uid() async throws -> String {
        let url = URL(string: "https://auth.chaoxing.com/")!
        let snapshot = await session.snapshot()
        guard let value = snapshot.cookies.first(where: {
            ["uid", "_uid"].contains($0.name.lowercased()) && $0.matches(url)
        })?.value, !value.isEmpty, value.allSatisfy({ $0.isASCII && $0.isNumber }) else {
            throw CampusError.sessionExpired
        }
        return value
    }

    // Retry an explicitly repeatable operation from its authorization entry point.
    // In particular, a renewed session must not reuse an old token or Cookie header.
    func read<T>(_ operation: @escaping @Sendable () async throws -> T) async throws -> T {
        let generation = await session.generation
        do { return try await campusRead(operation) }
        catch CampusError.sessionExpired {
            try Task.checkCancellation()
            let active = await coordinator.current
            guard active === session else { throw CampusError.sessionExpired }
            let current = await session.generation
            if current == generation { try await coordinator.reauthenticate() }
            return try await campusRead(operation)
        }
    }

    func validate(_ url: URL, hosts: Set<String>) throws {
        guard url.scheme == "https", url.port == nil || url.port == 443,
              url.user == nil, url.password == nil, hosts.contains(url.host?.lowercased() ?? "") else {
            throw CampusError.disallowedRedirect
        }
    }

    func request(_ url: URL, hosts: Set<String>, headers: [String: String] = [:],
                 form: String? = nil, body: ServiceBody? = nil, timeout: Double = 45, redirects: Bool = false) async throws -> CampusPage {
        try Task.checkCancellation()
        try validate(url, hosts: hosts)
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: timeout)
        if let body {
            request.httpMethod = "POST"
            request.httpBody = body.data
            request.setValue(body.type, forHTTPHeaderField: "Content-Type")
        } else if let form {
            request.httpMethod = "POST"
            request.httpBody = Data(form.utf8)
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        }
        for (key, value) in headers { request.setValue(value, forHTTPHeaderField: key) }
        request.setValue(CampusHTTPDefaults.userAgent, forHTTPHeaderField: "User-Agent")
        let generation = await session.generation
        request.setValue(await session.cookieHeader(for: url), forHTTPHeaderField: "Cookie")
        let (data, response) = try await transport.send(request)
        try Task.checkCancellation()
        guard await session.mergeCookies(from: response, for: url, generation: generation) else {
            throw CampusError.sessionExpired
        }
        if [401,403].contains(response.statusCode) { throw CampusError.sessionExpired }
        if (300..<400).contains(response.statusCode) {
            guard redirects else { throw CampusError.sessionExpired }
        } else if !(200..<300).contains(response.statusCode) {
            throw CampusError.serviceHTTP(status: response.statusCode)
        }
        return CampusPage(url: url, data: data, response: response)
    }
}

nonisolated extension CampusPage {
    func redirect() throws -> URL? {
        guard (300..<400).contains(response.statusCode) else { return nil }
        guard let location = response.value(forHTTPHeaderField: "Location"),
              let target = URL(string: location, relativeTo: url)?.absoluteURL else { throw CampusError.invalidURL }
        return target
    }
}

extension HUNAUEnvironment {
    func services(_ session: CampusSession) -> ServiceClient {
        ServiceClient(session: session, coordinator: sessionCoordinator, transport: transport)
    }
}
