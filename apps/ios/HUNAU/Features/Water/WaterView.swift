import Foundation
import Combine
import SwiftUI
import CommonCrypto

// The campus gateway specifies AES-128 ECB with PKCS padding for datajson.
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
