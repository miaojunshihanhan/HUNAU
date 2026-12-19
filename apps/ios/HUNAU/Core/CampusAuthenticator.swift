import Foundation
import Security

/// Performs the CIMS/CAS flow used by the Android client. The HTML parser is
/// deliberately small because the login page only contributes configuration,
/// hidden form fields and the final account confirmation text.
nonisolated public final class CampusAuthenticator: @unchecked Sendable {
    private let transport: CampusHTTPTransport

    public init(transport: CampusHTTPTransport = URLSessionCampusTransport()) {
        self.transport = transport
    }

    public func login(account rawAccount: String, password: String) async throws -> CampusSession {
        let account = rawAccount.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !account.isEmpty, !password.isEmpty else {
            throw CampusError.loginProblem(reason: "请输入学号和密码", code: nil)
        }

        let session = CampusSession(account: account)
        let loader = CampusPageLoader(session: session, transport: transport)
        let service = "https://\(CampusEndpoint.portalHost)/login"
        let start = try makeURL("https://\(CampusEndpoint.ssoHost)/cas/login?service=\(formEncode(service))")
        let parent = try await loader.page(start: start)
        guard parent.url.host?.lowercased() == CampusEndpoint.ssoHost else {
            throw CampusError.loginProblem(reason: "未能打开学校统一认证页面", code: nil)
        }

        let html = parent.text()
        let configuration = try CIMSConfiguration(html: html)
        if !configuration.option("username").isEmpty || html.contains("submit_callback") {
            throw CampusError.unsupportedAuthentication(reason: "本次登录需要额外验证，请在学校认证页完成")
        }

        let signatures = configuration.option("sig_request").split(separator: ":", omittingEmptySubsequences: false).map(String.init)
        guard signatures.count == 2, !signatures[0].isEmpty else {
            throw CampusError.loginProblem(reason: "未识别学校认证签名", code: nil)
        }
        let base = try makeURL(configuration.option("host").trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/")
        guard base.host?.lowercased() == CampusEndpoint.ssoHost else { throw CampusError.disallowedRedirect }

        var frameComponents = URLComponents(url: base.appendingPathComponent("login.html"), resolvingAgainstBaseURL: false)
        frameComponents?.queryItems = [
            URLQueryItem(name: "view", value: "frame"),
            URLQueryItem(name: "type", value: "0"),
            URLQueryItem(name: "sign", value: signatures[0]),
            URLQueryItem(name: "parent", value: parent.url.absoluteString),
            URLQueryItem(name: "version", value: configuration.option("version", fallback: "v2")),
            URLQueryItem(name: "email", value: configuration.option("email")),
            URLQueryItem(name: "reAuthError", value: configuration.option("reAuthError"))
        ]
        let iframe = try makeURL(frameComponents?.url?.absoluteString ?? "")
        guard (try await loader.page(start: iframe, referer: parent.url)).url == iframe else {
            throw CampusError.loginProblem(reason: "学校认证页面加载失败", code: nil)
        }

        let appURL = URLComponents(url: parent.url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "service" })?.value ?? service
        let encodedSign = formEncode(signatures[0]).replacingOccurrences(of: "%7C", with: "|")
        let common = ["sign": encodedSign, "username": account, "type": "8", "appUrl": appURL]
        let policy = try await verify(path: "getqrcode", parameters: [
            "type": "0", "sign": encodedSign, "username": "", "urlCode": appURL
        ], get: true, base: base, referer: iframe, loader: loader)
        let policyValue = string(policy["policy"])
        let authTypes = string(policy["authtypes"]).split(separator: ",").map(String.init)
        guard ["0", "1"].contains(policyValue), authTypes.contains("8") else {
            throw CampusError.unsupportedAuthentication(reason: "学校要求其他验证方式")
        }

        let issued = try await verify(path: "othertype", parameters: common, get: false, base: base, referer: iframe, loader: loader)
        guard let responseBody = issued["response_body"] as? [String: Any],
              string(responseBody["encryptor"]) == "INTERNATIONAL" else {
            throw CampusError.loginProblem(reason: "学校认证参数格式异常", code: nil)
        }
        let token = string(responseBody["token"])
        let encrypted = try encrypt(password + "|" + token, publicKey: string(responseBody["publicKey"]))
        let proofResponse = try await verify(path: "checkAuthcode", parameters: common.merging([
            "token": token, "authcode": encrypted, "vericode": "", "verificationcode": "", "uuid": ""
        ]) { _, new in new }, get: false, base: base, referer: iframe, loader: loader)
        guard let proofBody = proofResponse["response_body"] as? [String: Any] else {
            throw CampusError.loginProblem(reason: "学校认证响应格式异常", code: nil)
        }
        let proof = string(proofBody["usersign"])
        guard !proof.isEmpty else { throw CampusError.loginProblem(reason: "学校认证未返回签名", code: nil) }

        let formID = configuration.option("formid")
        let hidden = hiddenFields(in: html, formID: formID)
        guard hidden.contains(where: { $0.0 == "execution" && !$0.1.isEmpty }) else {
            throw CampusError.loginProblem(reason: "学校认证表单已变化，请稍后重试", code: nil)
        }
        let argument = configuration.option("postArgument", fallback: "sig_response")
        let postAction = configuration.option("postaction")
        guard let landingURL = URL(string: postAction, relativeTo: parent.url)?.absoluteURL else {
            throw CampusError.invalidURL
        }
        let finalFields = hidden.filter { $0.0 != argument } + [(argument, proof + ":" + signatures[1])]
        let landing = try await loader.page(start: landingURL, fields: finalFields, referer: parent.url)
        guard landing.url.host?.lowercased() == CampusEndpoint.portalHost else {
            throw CampusError.loginProblem(reason: "未能确认门户账号身份", code: nil)
        }
        let finalText = stripHTML(landing.text())
        if let match = finalText.range(of: #"(?:学工号|学号|工号)\s*[：:]\s*[\w.@-]+"#, options: .regularExpression),
           String(finalText[match]).contains(account) {
            return session
        }
        throw CampusError.loginProblem(reason: "未能确认门户账号身份", code: nil)
    }

    private func verify(
        path: String,
        parameters: [String: String],
        get: Bool,
        base: URL,
        referer: URL,
        loader: CampusPageLoader
    ) async throws -> [String: Any] {
        var components = URLComponents(url: base.appendingPathComponent("api/verify/\(path)"), resolvingAgainstBaseURL: false)
        if get { components?.queryItems = parameters.map { URLQueryItem(name: $0.key, value: $0.value) } }
        guard let target = components?.url else { throw CampusError.invalidURL }
        let page = try await loader.page(start: target, fields: get ? nil : Array(parameters), referer: referer, ajax: true)
        guard let object = try JSONSerialization.jsonObject(with: page.data) as? [String: Any] else {
            throw CampusError.decoding(reason: "学校认证响应格式异常")
        }
        let status = string(object["status"])
        guard status == "1000" else {
            let reason: String
            switch status {
            case "9011", "9052": reason = "账号、密码或验证码校验失败"
            case "90091": reason = "需要图形验证码，请在学校认证页完成验证"
            case "9401": reason = "请先在学校认证页初始化或重置密码"
            case "9009": reason = "会话已过期或需要其他认证方式，请重新登录"
            case "9001": reason = "认证签名失效，请重新登录"
            case "9005": reason = "登录过于频繁，请稍后重试"
            default: reason = "学校认证服务拒绝了本次登录"
            }
            throw CampusError.loginProblem(reason: reason, code: status.isEmpty ? nil : status)
        }
        return object
    }

    private func encrypt(_ value: String, publicKey: String) throws -> String {
        let cleaned = publicKey.replacingOccurrences(of: #"-----[^-]+-----|\s+"#, with: "", options: .regularExpression)
        guard let keyData = Data(base64Encoded: cleaned) else { throw CampusError.decoding(reason: "学校认证公钥格式异常") }
        var error: Unmanaged<CFError>?
        let attributes: [CFString: Any] = [
            kSecAttrKeyType: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass: kSecAttrKeyClassPublic,
            kSecAttrKeySizeInBits: 2048
        ]
        guard let key = SecKeyCreateWithData(keyData as CFData, attributes as CFDictionary, &error) else {
            throw CampusError.decoding(reason: "无法读取学校认证公钥")
        }
        guard let encrypted = SecKeyCreateEncryptedData(key, .rsaEncryptionPKCS1, Data(value.utf8) as CFData, &error) else {
            throw CampusError.decoding(reason: "无法生成学校认证密码证明")
        }
        return (encrypted as Data).base64EncodedString()
    }
}

nonisolated private struct CIMSConfiguration {
    let values: String

    init(html: String) throws {
        let pattern = #"CIMS\.init\s*\(\s*\{([\s\S]*?)\}\s*\)"#
        guard let match = html.range(of: pattern, options: .regularExpression) else {
            throw CampusError.loginProblem(reason: "未识别学校登录页面", code: nil)
        }
        let block = String(html[match])
        guard let open = block.firstIndex(of: "{"), let close = block.lastIndex(of: "}"), open < close else {
            throw CampusError.loginProblem(reason: "未识别学校登录配置", code: nil)
        }
        values = String(block[block.index(after: open)..<close])
    }

    func option(_ key: String, fallback: String = "") -> String {
        let pattern = #"(?:^|,)\s*"# + NSRegularExpression.escapedPattern(for: key) + #"\s*:\s*([\"'])([\s\S]*?)\1\s*(?=,|$)"#
        guard let match = values.range(of: pattern, options: .regularExpression) else { return fallback }
        let matched = String(values[match])
        guard let colon = matched.firstIndex(of: ":") else { return fallback }
        let raw = String(matched[matched.index(after: colon)...]).trimmingCharacters(in: .whitespacesAndNewlines)
        guard raw.count >= 2 else { return fallback }
        return decodeJavaScriptEscapes(String(raw.dropFirst().dropLast()))
    }
}

nonisolated private func hiddenFields(in html: String, formID: String) -> [(String, String)] {
    let formPattern = #"<form\b[^>]*\bid=[\"']"# + NSRegularExpression.escapedPattern(for: formID) + #"[\"'][^>]*>([\s\S]*?)</form>"#
    let form = html.range(of: formPattern, options: [.regularExpression, .caseInsensitive]).map { String(html[$0]) } ?? html
    let inputPattern = #"<input\b[^>]*>"#
    let inputRegex = try? NSRegularExpression(pattern: inputPattern, options: [.caseInsensitive])
    let inputMatches = inputRegex?.matches(in: form, range: NSRange(form.startIndex..<form.endIndex, in: form))
        .compactMap { Range($0.range, in: form) } ?? []
    return inputMatches.compactMap { range in
        let input = String(form[range])
        guard input.range(of: #"type\s*=\s*[\"']hidden[\"']"#, options: [.regularExpression, .caseInsensitive]) != nil else { return nil }
        guard let name = attribute("name", in: input), !name.isEmpty else { return nil }
        return (name, attribute("value", in: input) ?? "")
    }
}

nonisolated private func attribute(_ name: String, in input: String) -> String? {
    let pattern = #"\b"# + NSRegularExpression.escapedPattern(for: name) + #"\s*=\s*([\"'])([\s\S]*?)\1"#
    guard let range = input.range(of: pattern, options: [.regularExpression, .caseInsensitive]) else { return nil }
    let value = String(input[range])
    guard let first = value.firstIndex(of: "=") else { return nil }
    return String(value[value.index(after: first)...]).trimmingCharacters(in: CharacterSet(charactersIn: " \t\"'"))
}

nonisolated private func stripHTML(_ html: String) -> String {
    html.replacingOccurrences(of: #"<[^>]+>"#, with: " ", options: .regularExpression)
        .replacingOccurrences(of: "&nbsp;", with: " ")
        .replacingOccurrences(of: "&amp;", with: "&")
        .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
}

nonisolated private func string(_ value: Any?) -> String {
    if let value = value as? String { return value }
    if let value = value as? NSNumber { return value.stringValue }
    return ""
}

nonisolated private func formEncode(_ value: String) -> String {
    value.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed.subtracting(CharacterSet(charactersIn: "+&="))) ?? value
}

nonisolated private func makeURL(_ value: String) throws -> URL {
    guard let url = URL(string: value) else { throw CampusError.invalidURL }
    return url
}

/// CIMS embeds JavaScript string literals in the HTML. In particular, the
/// school currently returns `https:\/\/...`, which must be decoded before the
/// value is passed to Foundation URL parsing.
nonisolated private func decodeJavaScriptEscapes(_ value: String) -> String {
    var output = ""
    output.reserveCapacity(value.count)
    var escaping = false

    for character in value {
        if escaping {
            switch character {
            case "n": output.append("\n")
            case "r": output.append("\r")
            case "t": output.append("\t")
            case "\\", "/", "\"", "'": output.append(character)
            default:
                output.append("\\")
                output.append(character)
            }
            escaping = false
        } else if character == "\\" {
            escaping = true
        } else {
            output.append(character)
        }
    }
    if escaping { output.append("\\") }
    return output
}
