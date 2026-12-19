import Foundation

/// Sends non-navigation requests with the same manual Cookie and authentication
/// rules as CampusPageLoader. Redirect-sensitive form flows stay in the loader.
public actor CampusRequestClient {
    private let session: CampusSession
    private let transport: CampusHTTPTransport
    private let reauthenticate: (@Sendable () async throws -> Void)?

    public init(
        session: CampusSession,
        transport: CampusHTTPTransport = URLSessionCampusTransport(),
        reauthenticate: (@Sendable () async throws -> Void)? = nil
    ) {
        self.session = session
        self.transport = transport
        self.reauthenticate = reauthenticate
    }

    public func send(_ original: URLRequest) async throws -> CampusPage {
        guard let url = original.url else { throw CampusError.invalidURL }
        guard url.scheme?.lowercased() == "https",
              url.port == nil || url.port == 443,
              let host = url.host?.lowercased(), CampusEndpoint.allowedHosts.contains(host),
              url.user == nil, url.password == nil else {
            throw CampusError.disallowedRedirect
        }
        let method = (original.httpMethod ?? "GET").uppercased()
        var request = original
        request.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Safari/604.1", forHTTPHeaderField: "User-Agent")

        for attempt in 0...1 {
            if request.value(forHTTPHeaderField: "Cookie") == nil,
               let cookie = await session.cookieHeader(for: url) {
                request.setValue(cookie, forHTTPHeaderField: "Cookie")
            }
            let (data, response) = try await transport.send(request)
            await session.mergeCookies(from: response, for: url)
            if response.statusCode == 401, attempt == 0, ["GET", "HEAD"].contains(method), let reauthenticate {
                try await reauthenticate()
                continue
            }
            guard (200..<300).contains(response.statusCode) else {
                if response.statusCode == 401 { throw CampusError.sessionExpired }
                throw CampusError.serviceHTTP(status: response.statusCode)
            }
            return CampusPage(url: url, data: data, response: response)
        }
        throw CampusError.sessionExpired
    }

    public func jsonObject(_ request: URLRequest) async throws -> Any {
        let page = try await send(request)
        do { return try JSONSerialization.jsonObject(with: page.data) }
        catch { throw CampusError.decoding(reason: "服务响应 JSON 格式异常") }
    }
}
