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

nonisolated enum WaterAction: String {
    case devices = "bathroom/getBindTermList", start = "boiling/termcodeOpenValve", end = "boiling/endUse"
    var title: String {
        switch self {
        case .devices: return "查询绑定设备"
        case .start: return "开始用水"
        case .end: return "结束用水"
        }
    }
    static func valid(_ code: String) -> Bool { code.utf8.count == 6 && code.utf8.allSatisfy { (48...57).contains($0) } }
    static func preferred(_ bound: [String], last: String?) -> String {
        let validCodes = bound.filter(valid)
        if let last, valid(last), validCodes.isEmpty || validCodes.contains(last) { return last }
        return validCodes.first ?? ""
    }
    func form(_ id: String, _ device: String) throws -> String {
        let base = "openid=" + id.queryValue
        if self == .devices { return base }
        guard Self.valid(device) else { throw ServiceMessage("请输入六位设备号") }
        return base + "&poscode=" + device
    }
    func send(_ client: ServiceClient, _ id: String, _ code: String) async throws -> CampusJSON {
        let base = CardService.base
        let from = self == .devices ? "\(base)/waterpage/waterHomePage?openid=\(id.queryValue)&displayflag=1&id=45" : base + "/"
        let headers = ["X-Requested-With":"XMLHttpRequest","Origin":base,"Referer":from,
                       "Accept":"application/json, text/javascript, */*; q=0.01"]
        let page = try await client.request(URL(string: base + "/" + rawValue)!, hosts: [CampusEndpoint.cardHost],
                                            headers: headers, form: form(id, code))
        if page.text().serviceTrim.hasPrefix("<") { throw CampusError.sessionExpired }
        return try page.text().object()
    }
}

@MainActor final class WaterModel: ObservableObject {
    @Published var devices = [(String,String)]()
    @Published var selected = ""
    @Published var running = false
    @Published var busy = false
    @Published var message = ""
    @Published var details = ""
    private var edited = false

    func select(_ code: String) {
        guard !busy && !running && code.count <= 6 && code.utf8.allSatisfy({ (48...57).contains($0) }) else { return }
        edited = true
        selected = code
        message = ""
    }

    func run(_ action: WaterAction, client: ServiceClient, store: CampusLocalStoreProtocol) async {
        let code = selected
        let query = action == .devices
        guard !busy, query || WaterAction.valid(code) else { return }
        busy = true
        defer { busy = false }
        message = ""
        if !query { details = "" }
        do {
            let object: CampusJSON
            if query {
                object = try await CardService.read(client) { try await action.send(client, $0.openID, code) }
            } else {
                let id: String
                if let cached = await client.session.home?.parameter("openid"), !cached.isEmpty { id = cached }
                else { id = try await CardService.read(client) { $0.openID } }
                object = try await action.send(client, id, code)
            }
            let result = object["resultData"] as? CampusJSON ?? [:]
            guard let accepted = object["success"] as? Bool else { throw CampusError.invalidResponse }
            if !query || !accepted {
                let info = [("设备",result.field("posname")), ("结果",result.field("returncode")),
                            ("说明",result.field("returnmsg").or(object.field("message","msg"))), ("流水号",result.field("cmdrecno"))]
                details = info.filter { !$0.1.isEmpty }.map { $0.0 + "：" + $0.1 }.joined(separator: "\n")
            }
            guard accepted else { message = action.title + "失败，服务端未接受请求"; return }
            if query {
                guard object["resultData"] is CampusJSON else { throw CampusError.invalidResponse }
                devices = (result["data"] as? [CampusJSON] ?? []).map { ($0.field("poscode"),$0.field("posname")) }
                if !edited && !running {
                    selected = WaterAction.preferred(devices.map { $0.0 }, last: store.device(account: client.session.account))
                }
            } else {
                guard !result.field("returncode").isEmpty else { throw CampusError.invalidResponse }
                if result.field("returncode").uppercased() == "SUCCESS" {
                    running = action == .start
                    if running { store.saveDevice(account: client.session.account, code: code) }
                    let name = (devices.first { $0.0 == code }?.1 ?? "").or(result.field("posname")).or(code)
                    message = name + (running ? " · 开启成功" : " · 结束成功")
                } else {
                    let reason = result.field("returnmsg")
                    message = action.title + "失败，" + (["","null","undefined"].contains(reason) ? "设备正在使用中，请通知小伙伴关水哦" : reason)
                }
            }
        } catch { message = query ? "设备查询失败，\(error.localizedDescription)" : "操作结果待确认，请核对设备状态" }
    }
}

struct WaterView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment
    let client: ServiceClient
    @ObservedObject var model: WaterModel
    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                CampusHeader(title: "用水服务")
                ServiceSection(title: "") {
                    HStack {
                        Text("绑定设备").font(HUNAUTypography.titleMedium)
                        Spacer()
                        CampusIconAction(label: "刷新绑定设备", action: { run(.devices) }) {
                            Image("refresh").resizable().frame(width: 22, height: 22)
                        }
                    }
                    ForEach(model.devices, id: \.0) { code, name in
                        Button(name.or(code)) { model.select(code) }
                            .disabled(model.running).frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                WaterDeviceCodeInput(text: Binding(get: { model.selected }, set: model.select), enabled: !model.running)
                CampusActionButton(label: model.running ? "结束用水" : "开始用水", action: {
                    run(model.running ? .end : .start)
                }, enabled: WaterAction.valid(model.selected), destructive: model.running)
                if model.busy { ProgressView() }
                if !model.message.isEmpty { Text(model.message) }
                if !model.details.isEmpty { ServiceSection(title: "操作详情") { Text(model.details).textSelection(.enabled) } }
            }.padding(16).disabled(model.busy)
        }.task { if !model.running { await model.run(.devices, client: client, store: environment.localStore) } }
    }
    private func run(_ action: WaterAction) {
        Task { await model.run(action, client: client, store: environment.localStore) }
    }
}

private struct WaterDeviceCodeInput: View {
    @Binding var text: String
    let enabled: Bool
    @FocusState private var focused: Bool
    private var characters: [Character] { Array(text) }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("六位设备编号")
            ZStack {
                TextField("", text: $text)
                    .keyboardType(.numberPad).focused($focused).opacity(0.01)
                    .disabled(!enabled).onChange(of: text) { value in
                        let digits = String(value.filter { $0.isNumber }.prefix(6))
                        if digits != value { text = digits }
                    }
                HStack(spacing: 4) {
                    ForEach(0..<6, id: \.self) { index in
                        Text(characters.indices.contains(index) ? String(characters[index]) : "·")
                            .font(.title3).frame(maxWidth: .infinity, minHeight: 50)
                            .overlay(RoundedRectangle(cornerRadius: 8).stroke(index == text.count && focused ? HUNAUColors.primary : HUNAUColors.onSurfaceVariant.opacity(0.25)))
                    }
                }.contentShape(Rectangle()).onTapGesture { if enabled { focused = true } }
            }
        }
    }
}
