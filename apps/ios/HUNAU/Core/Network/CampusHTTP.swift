import Foundation

// Mirrors Android HttpDefaults.kt. The Android interceptor sets this after all
// endpoint-specific headers, including the academic and WebVPN requests.
nonisolated enum CampusHTTPDefaults {
    static let userAgent = "Mozilla/5.0 (Linux; Android 16; PLC110 Build/BP2A.250605.015; wv) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.7827.91 Mobile Safari/537.36 " +
        "(schild:00000000000000000000000000000000) (device:PLC110) Language/zh_CN " +
        "com.chaoxing.mobile/ChaoXingStudy_3_6.7.2_android_phone_10936_311 " +
        "(@Kalimdor)_00000000000000000000000000000000"
}

nonisolated public struct CampusPage: Sendable {
    public let url: URL
    public let data: Data
    public let response: HTTPURLResponse

    public init(url: URL, data: Data, response: HTTPURLResponse) {
        self.url = url
        self.data = data
        self.response = response
    }

    public func text(encoding: String.Encoding = .utf8) -> String {
        String(data: data, encoding: encoding) ?? String(decoding: data, as: UTF8.self)
    }
}

nonisolated public protocol CampusHTTPTransport: AnyObject, Sendable {
    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse)
}

nonisolated private final class CampusRedirectBlocker: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

nonisolated public final class URLSessionCampusTransport: CampusHTTPTransport, @unchecked Sendable {
    private let session: URLSession
    private let delegate: CampusRedirectBlocker

    public init(configuration: URLSessionConfiguration = .ephemeral) {
        delegate = CampusRedirectBlocker()
        let configuration = configuration
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.timeoutIntervalForRequest = 45
        configuration.timeoutIntervalForResource = 45
        session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
    }

    public func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        do {
            let result = try await session.data(for: request)
            guard let response = result.1 as? HTTPURLResponse else { throw CampusError.invalidResponse }
            return (result.0, response)
        } catch let error as CampusError {
            throw error
        } catch let error as URLError {
            let message: String
            switch error.code {
            case .timedOut: message = "连接学校服务超时，请稍后重试"
            case .cannotFindHost, .dnsLookupFailed: message = "无法解析学校服务地址，请检查网络"
            case .serverCertificateUntrusted, .secureConnectionFailed: message = "与学校服务建立安全连接失败"
            case .notConnectedToInternet: message = "当前没有网络连接，请检查网络设置"
            default: message = "网络连接失败，请重试"
            }
            throw CampusError.network(reason: message)
        } catch {
            throw CampusError.network(reason: error.localizedDescription)
        }
    }
}

public actor CampusPageLoader {
    private let session: CampusSession
    private let transport: CampusHTTPTransport
    private let cachePolicy: URLRequest.CachePolicy
    private let reauthenticate: (@Sendable () async throws -> Void)?
    private let maxRedirects = 14

    public init(
        session: CampusSession,
        transport: CampusHTTPTransport = URLSessionCampusTransport(),
        cachePolicy: URLRequest.CachePolicy = .useProtocolCachePolicy,
        reauthenticate: (@Sendable () async throws -> Void)? = nil
    ) {
        self.session = session
        self.transport = transport
        self.cachePolicy = cachePolicy
        self.reauthenticate = reauthenticate
    }

    public func page(start: URL, fields: [(String, String)]? = nil,
                     referer: URL? = nil, ajax: Bool = false) async throws -> CampusPage {
        for attempt in 0...1 {
            do {
                let page = try await pageOnce(start: start, fields: fields, referer: referer, ajax: ajax)
                if fields == nil, looksLikeExpiredSSO(page) {
                    guard let reauthenticate else { return page }
                    if attempt == 0 {
                        try await reauthenticate()
                        continue
                    }
                    throw CampusError.sessionExpired
                }
                return page
            } catch let error as CampusError where error == .sessionExpired && attempt == 0 && fields == nil {
                guard let reauthenticate else { throw CampusError.sessionExpired }
                try await reauthenticate()
            }
        }
        throw CampusError.sessionExpired
    }

    private func pageOnce(start: URL, fields: [(String, String)]?, referer: URL?, ajax: Bool) async throws -> CampusPage {
        var url = try validated(start)
        var form = fields

        for _ in 0..<maxRedirects {
            var request = URLRequest(url: url)
            request.cachePolicy = cachePolicy
            request.httpMethod = form == nil ? "GET" : "POST"
            request.setValue(CampusHTTPDefaults.userAgent, forHTTPHeaderField: "User-Agent")
            if let referer, referer.host == url.host { request.setValue(referer.absoluteString, forHTTPHeaderField: "Referer") }
            if ajax { request.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With") }
            if let form {
                guard url.host == CampusEndpoint.ssoHost else { throw CampusError.disallowedRedirect }
                request.httpBody = form.map { "\(percentEncode($0.0))=\(percentEncode($0.1))" }.joined(separator: "&").data(using: .utf8)
                request.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
                request.setValue("https://\(CampusEndpoint.ssoHost)", forHTTPHeaderField: "Origin")
            }
            let generation = await session.generation
            if let cookie = await session.cookieHeader(for: url) { request.setValue(cookie, forHTTPHeaderField: "Cookie") }

            let (data, response) = try await transport.send(request)
            guard await session.mergeCookies(from: response, for: url, generation: generation) else { throw CampusError.sessionExpired }
            if (300..<400).contains(response.statusCode), let location = response.value(forHTTPHeaderField: "Location") {
                guard !ajax, (form == nil || [301, 302, 303].contains(response.statusCode)) else { throw CampusError.disallowedRedirect }
                guard let next = URL(string: location, relativeTo: url)?.absoluteURL else { throw CampusError.invalidURL }
                // The Android client upgrades legacy HTTP redirects from the
                // same approved campus hosts to HTTPS. Some CAS deployments
                // still emit these redirects during the final login handoff.
                url = try validatedRedirect(next)
                form = nil
                continue
            }
            if response.statusCode == 401 { throw CampusError.sessionExpired }
            guard (200..<300).contains(response.statusCode) else { throw CampusError.serviceHTTP(status: response.statusCode) }
            return CampusPage(url: url, data: data, response: response)
        }
        throw CampusError.redirectLimit
    }

    private func looksLikeExpiredSSO(_ page: CampusPage) -> Bool {
        guard page.url.host?.lowercased() == CampusEndpoint.ssoHost else { return false }
        let body = page.text()
        return body.localizedCaseInsensitiveContains("CIMS.init") ||
            body.localizedCaseInsensitiveContains("id=\"casLoginForm\"") ||
            body.localizedCaseInsensitiveContains("name=\"execution\"")
    }

    private func validated(_ url: URL) throws -> URL {
        guard url.scheme?.lowercased() == "https", url.port == nil || url.port == 443,
              url.user == nil, url.password == nil,
              let host = url.host?.lowercased(), CampusEndpoint.allowedHosts.contains(host) else {
            throw CampusError.disallowedRedirect
        }
        return url
    }

    private func validatedRedirect(_ url: URL) throws -> URL {
        if url.scheme?.lowercased() == "http" {
            guard url.port == nil || url.port == 80,
                  url.user == nil, url.password == nil,
                  let host = url.host?.lowercased(), CampusEndpoint.allowedHosts.contains(host),
                  var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
                throw CampusError.disallowedRedirect
            }
            components.scheme = "https"
            components.port = 443
            guard let upgraded = components.url else { throw CampusError.invalidURL }
            return try validated(upgraded)
        }
        return try validated(url)
    }

    private func percentEncode(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed.subtracting(CharacterSet(charactersIn: "+&="))) ?? value
    }
}

nonisolated public func campusRead<T>(_ operation: @escaping () async throws -> T) async throws -> T {
    for delay in [UInt64(400_000_000), UInt64(1_200_000_000)] {
        try Task.checkCancellation()
        do { return try await operation() }
        catch let error as CampusError where error.requestFailure() == .transient {
            try await Task.sleep(nanoseconds: delay)
        }
        catch { throw error }
    }
    try Task.checkCancellation()
    return try await operation()
}
