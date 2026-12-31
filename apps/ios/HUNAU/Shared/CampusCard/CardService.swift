import Foundation
import Combine
import SwiftUI
import CommonCrypto

// The campus gateway specifies AES-128 ECB with PKCS padding for datajson.
nonisolated enum Dkyw {
    private static func crypt(_ input: Data, key: String, operation: CCOperation) throws -> Data {
        guard key.utf8.count == Int(kCCKeySizeAES128) else { throw CampusError.invalidResponse }
        let capacity = input.count + Int(kCCBlockSizeAES128)
        var output = Data(count: capacity)
        var length = 0
        let status: CCCryptorStatus = Data(key.utf8).withUnsafeBytes { (keyBytes: UnsafeRawBufferPointer) in
            input.withUnsafeBytes { (bytes: UnsafeRawBufferPointer) in
                output.withUnsafeMutableBytes { (out: UnsafeMutableRawBufferPointer) in
                    CCCrypt(operation, CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionPKCS7Padding | kCCOptionECBMode),
                            keyBytes.baseAddress, Int(kCCKeySizeAES128), nil, bytes.baseAddress, input.count,
                            out.baseAddress, capacity, &length)
                }
            }
        }
        guard status == CCCryptorStatus(kCCSuccess) else { throw CampusError.decoding(reason: "校园卡响应加密格式异常") }
        return output.prefix(length)
    }

    static func encrypt(_ data: Data) throws -> String {
        let chars = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")
        let key = String((0..<16).map { _ in chars.randomElement()! })
        let prefix = String((String(key.dropFirst(10)) + String(key.prefix(10))).reversed())
        return prefix + (try crypt(data, key: key, operation: CCOperation(kCCEncrypt))).base64EncodedString()
    }

    static func decrypt(_ value: String) throws -> Data {
        let prefix = String(value.prefix(16).reversed())
        let key = String(prefix.dropFirst(6)) + String(prefix.prefix(6))
        guard let data = Data(base64Encoded: String(value.dropFirst(16))), !data.isEmpty else { throw CampusError.invalidResponse }
        return try crypt(data, key: key, operation: CCOperation(kCCDecrypt))
    }

    static func decode(_ raw: Data) throws -> Any {
        var object = try JSONSerialization.jsonObject(with: raw, options: .fragmentsAllowed)
        if let string = object as? String {
            object = try JSONSerialization.jsonObject(with: Data(string.replacingOccurrences(of: "&quot;", with: "\"").utf8))
        }
        if let encrypted = (object as? CampusJSON)?["datajson"] as? String {
            return try JSONSerialization.jsonObject(with: decrypt(encrypted))
        }
        return object
    }
}

nonisolated extension Dictionary where Key == String, Value == Any {
    func flag(_ key: String) -> Bool? {
        switch field(key).lowercased() {
        case "true","1": return true
        case "false","0": return false
        default: return nil
        }
    }
}

nonisolated struct CardService: Sendable {
    static let base = "https://" + CampusEndpoint.cardHost
    let client: ServiceClient
    let entry: CampusPage
    let openID: String
    var cardPage: URL { url("/cardpay/openCardPay", "&displayflag=1&id=28") }
    func url(_ path: String, _ extra: String = "") -> URL {
        URL(string: Self.base + path + "?openid=" + openID.queryValue + extra)!
    }

    static func read<T>(_ client: ServiceClient, _ block: @escaping @Sendable (CardService) async throws -> T) async throws -> T {
        try await client.read {
            for attempt in 0...1 {
                do {
                    let home = try await client.cardHome()
                    guard let id = home.url.parameter("openid"), !id.isEmpty else { throw CampusError.sessionExpired }
                    await client.session.setHome(home.url)
                    return try await block(Self(client: client, entry: home, openID: id))
                } catch CampusError.sessionExpired {
                    await client.session.setHome(nil)
                    if attempt > 0 { throw CampusError.sessionExpired }
                }
            }
            throw CampusError.sessionExpired
        }
    }
    func page(_ url: URL, from: URL? = nil) async throws -> CampusPage {
        let loader = CampusPageLoader(session: client.session, transport: client.transport, cachePolicy: .reloadIgnoringLocalCacheData)
        let page = try await loader.page(start: url, referer: from)
        guard page.url.host == CampusEndpoint.cardHost, !page.text().contains("登录已过期"),
              !page.text().contains("会话已过期") else { throw CampusError.sessionExpired }
        return page
    }

    func post(_ path: String, _ fields: CampusJSON, from: URL? = nil) async throws -> Any {
        let encrypted = try Dkyw.encrypt(JSONSerialization.data(withJSONObject: fields))
        let data = try JSONSerialization.data(withJSONObject: ["datajson": encrypted])
        var headers = ["X-Requested-With":"XMLHttpRequest"]
        headers["Referer"] = from?.absoluteString
        let response = try await client.request(url(path, "&connect_redirect=1"), hosts: [CampusEndpoint.cardHost],
                                                headers: headers, body: ServiceBody(data: data, type: "application/json"))
        if response.text().serviceTrim.hasPrefix("<") { throw CampusError.sessionExpired }
        let result = try Dkyw.decode(response.data)
        if let object = result as? CampusJSON {
            let reason = object.field("message","msg")
            if ["openid无效","页面丢失","未登录","会话过期","会话失效","登录过期","重新登录","资源受限"].contains(where: { reason.contains($0) }) {
                throw CampusError.sessionExpired
            }
            if object.flag("success") == false || (object["code"] != nil && object.field("code") != "0" && object.flag("success") != true) {
                throw ServiceMessage(reason.or("校园卡服务拒绝请求"))
            }
        }
        return result
    }
}
