import Foundation
import SwiftUI
import Combine
import SwiftSoup
import UIKit

nonisolated struct RechargeCard: Sendable {
    let name, serial: String
    let balance: String?
    var label: String { [name,serial].filter { !$0.isEmpty }.joined(separator: " · ") }

    static func parse(_ html: String, home: String, requireSerialInput: Bool = false) throws -> Self {
        let doc = try SwiftSoup.parse(html)
        func field(_ key: String) throws -> String {
            try doc.select("input#\(key),input[name=\(key)]").attr("value").serviceTrim
        }
        let summary = try doc.select("p.bdb").text().captures(#"([^：:\s]+)\s*[：:]\s*([0-9]+)"#).first
        let input = try field("idserial")
        if requireSerialInput && input.isEmpty { throw ServiceMessage("无法读取校园卡，请检查当前是否处于可充值时段") }
        let serial = input.or(summary?[2] ?? "")
        guard !serial.isEmpty else { throw ServiceMessage("未获取到校园卡信息，请刷新") }
        let pattern = #"余额[\s：:¥￥]*([0-9]+(?:\.[0-9]+)?)"#
        let amount = try doc.text().captures(pattern).first?[1] ?? SwiftSoup.parse(home).text().captures(pattern).first?[1]
        return Self(name: try field("username").or(summary?[1] ?? ""), serial: serial, balance: amount)
    }
    func credited(_ after: Self, yuan: Int) -> Bool {
        guard serial == after.serial, !serial.isEmpty, let old = Decimal(string: balance ?? ""),
              let new = Decimal(string: after.balance ?? "") else { return false }
        return new - old == Decimal(yuan)
    }
}

nonisolated enum PayMethod: String, CaseIterable {
    case wechat = "1", alipay = "4"
    var title: String { self == .wechat ? "微信支付" : "支付宝" }
    static func amount(_ value: String) -> Int? {
        guard value.utf8.allSatisfy({ (48...57).contains($0) }), let n = Int32(value), n > 0 else { return nil }
        return Int(n)
    }
    func allowed(_ url: URL, webOnly: Bool = false) -> Bool {
        guard url.user == nil, url.password == nil, url.port == nil || url.port == 443 else { return false }
        let host = url.host?.lowercased() ?? ""
        if url.scheme == "https" {
            return self == .wechat ? ["wx.tenpay.com","payapp.weixin.qq.com"].contains(host) : host.hasSuffix(".alipay.com")
        }
        guard !webOnly else { return false }
        return self == .wechat ? url.scheme == "weixin" && host == "wap" : ["alipay","alipays"].contains(url.scheme ?? "")
    }
}

nonisolated enum PaymentStatus: Equatable {
    case pending, success, failed
    static func parse(_ path: String, html: String) throws -> Self {
        if path.contains("paySuccess") { return .success }
        let doc = try SwiftSoup.parse(html)
        let text = try doc.text()
        if text.contains("微信支付订单查询中") || html.contains("icon-wait.png") { return .pending }
        let message = try doc.select("#message").first()?.text()
        if text.contains("失败原因") || !(message ?? "").captures("失败|取消|已关闭|超时").isEmpty { return .failed }
        let body = try doc.body()?.text()
        let result = message ?? body ?? ""
        if !html.contains("static.css") && !result.captures("^(支付成功|充值成功)[！!。]?$").isEmpty { return .success }
        return .pending
    }
}

nonisolated struct Checkout: Sendable {
    let url: URL
    var body: String?
    var number: String?
    var returnURL = ""

    static func parse(_ data: CampusJSON, method: PayMethod) throws -> Self {
        if method == .wechat {
            guard let url = URL(string: data.field("mweb_url")), method.allowed(url, webOnly: true),
                  !data.field("partnerjourno").isEmpty else { throw CampusError.invalidResponse }
            let raw = data.field("returnurl").replacingOccurrences(of: "+", with: " ")
            let target = raw.removingPercentEncoding ?? raw
            return Self(url: url, number: data.field("partnerjourno"),
                        returnURL: target.hasPrefix("http://") ? "https://" + String(target.dropFirst(7)) : target)
        }
        let doc = try SwiftSoup.parse(data.field("htmlpost"))
        guard let form = try doc.select("form[action]").first(), let url = URL(string: try form.attr("action")),
              method.allowed(url, webOnly: true) else { throw CampusError.disallowedRedirect }
        let pairs = try form.select("input[name]").array().filter { !$0.hasAttr("disabled") }.map {
            try $0.attr("name").queryValue + "=" + $0.attr("value").queryValue
        }
        guard !pairs.isEmpty else { throw CampusError.invalidResponse }
        return Self(url: url, body: pairs.joined(separator: "&"))
    }

    // Submit signed forms once. The external browser cannot issue a POST or supply the campus Referer.
    func destination(_ method: PayMethod, transport: CampusHTTPTransport) async throws -> URL {
        guard method.allowed(url, webOnly: true) else { throw CampusError.disallowedRedirect }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        request.setValue(CardService.base + "/", forHTTPHeaderField: "Referer")
        if let body {
            request.httpMethod = "POST"
            request.httpBody = Data(body.utf8)
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await transport.send(request)
        if [301,302,303,307,308].contains(response.statusCode) {
            guard body == nil || ![307,308].contains(response.statusCode),
                  let location = response.value(forHTTPHeaderField: "Location"),
                  let target = URL(string: location, relativeTo: url)?.absoluteURL, method.allowed(target) else {
                throw CampusError.disallowedRedirect
            }
            return target
        }
        guard response.statusCode == 200 else { throw CampusError.serviceHTTP(status: response.statusCode) }
        let html = String(decoding: data, as: UTF8.self).replacingOccurrences(of: #"\/"#, with: "/")
            .replacingOccurrences(of: "&amp;", with: "&").replacingOccurrences(of: #"\u0026"#, with: "&")
        for match in html.captures(#"(?:weixin://wap|alipays?://)[^"'\s<>\\]+"#) {
            if let link = URL(string: match[0]), method.allowed(link) { return link }
        }
        if method == .wechat { return url }
        let doc = try SwiftSoup.parse(html)
        for link in try doc.select("a[href]") {
            if let target = URL(string: try link.attr("href")), method.allowed(target) { return target }
        }
        for match in html.captures(#"location(?:\.href)?\s*=\s*['"](https://[^'"]+)"#) {
            if let target = URL(string: match[1]), method.allowed(target) { return target }
        }
        throw ServiceMessage("收银台未提供可打开的支付链接，请核对支付记录")
    }
}

nonisolated extension CardService {
    static func info(_ client: ServiceClient, requireSerialInput: Bool = false) async throws -> (CardService, RechargeCard) {
        try await read(client) { api in
            let page = try await api.page(api.cardPage, from: api.entry.url)
            return (api, try RechargeCard.parse(page.text(), home: api.entry.text(), requireSerialInput: requireSerialInput))
        }
    }

    func create(_ card: RechargeCard, yuan: Int, method: PayMethod) async throws -> Checkout {
        guard yuan > 0 else { throw CampusError.invalidResponse }
        let binding: CampusJSON = ["idserial":card.serial,"payinfo":["cardpayWay":method.rawValue]]
        do { _ = try await post("/myaccount/userlastbind", binding, from: cardPage) }
        catch CampusError.network { /* Saving the preferred method is optional. */ }
        var fields: CampusJSON = ["txamt":String(yuan),"payWay":method.rawValue,"openid":openID,"idserial":card.serial]
        if method == .wechat { fields["tradetype"] = "WAP" }
        let path = method == .wechat ? "/wxpay/transferFromWx2Card" : "/alipay/transferFromAlipay2Card"
        guard let obj = try await post(path, fields, from: cardPage) as? CampusJSON,
              obj.flag("success") == true, let data = obj["resultData"] as? CampusJSON else { throw CampusError.invalidResponse }
        return try Checkout.parse(data, method: method)
    }

    func status(_ order: Checkout) async throws -> PaymentStatus {
        guard let number = order.number else { return .pending }
        let target = url("/wxpay/queryWxWapPayStatus","&partnerjourno=\(number.queryValue)&returnurl=\(order.returnURL.queryValue)")
        let result = try await page(target, from: cardPage)
        return try PaymentStatus.parse(result.url.path, html: result.text())
    }
}

struct RechargeControls: View {
    @Binding var amount: String
    let account, source: String
    let ready: Bool
    let pay: (Int) -> Void
    @State private var confirming = false
    var body: some View {
        let yuan = PayMethod.amount(amount)
        CampusTextField(text: $amount, label: "请输入整数充值金额").keyboardType(.numberPad)
        if !amount.isEmpty && yuan == nil { Text("请输入大于 0 的整数").foregroundStyle(.red) }
        CampusActionButton(label: "充值", action: { confirming = true }, enabled: ready && yuan != nil)
            .alert("确认充值", isPresented: $confirming) {
                Button("取消", role: .cancel) {}
                Button("确认充值") { if let yuan, ready { pay(yuan) } }
            } message: { Text("\(account)\n充值金额  \(amount) 元\n付款来源  \(source)") }
        Text("不可充值时间  当日23:00-次日1:00").font(.footnote).foregroundStyle(.secondary)
    }
}

@MainActor final class RechargeModel: ObservableObject {
    @Published var card: RechargeCard?
    @Published var amount = ""
    @Published var method = PayMethod.wechat
    @Published var busy = false
    @Published var message = ""
    @Published var external = false
    private var order: Checkout?
    private var before: (RechargeCard, Int)?
    private var pending = false

    func refresh(_ client: ServiceClient, returned: Bool = false) async {
        guard !busy else { return }
        busy = true
        external = false
        defer { busy = false }
        message = pending ? "支付结果待确认，请核对余额和支付记录" : ""
        do {
            if let order {
                let status = try await CardService.read(client) { try await $0.status(order) }
                if status != .pending {
                    self.order = nil
                    pending = false
                    message = status == .success ? "充值成功" : "支付未完成"
                }
            }
            let attempts = returned && before != nil ? 3 : 1
            for index in 0..<attempts {
                if index > 0 { try await Task.sleep(for: .seconds(2)) }
                let (_, latest) = try await CardService.info(client)
                card = latest
                guard let before else { return }
                if before.0.credited(latest, yuan: before.1) {
                    message = "充值成功"
                    self.before = nil
                    pending = false
                    return
                }
            }
            message = "暂未核实到账，请刷新余额或查看支付宝账单"
        } catch { message = pending ? "支付结果待确认，请核对余额和支付记录" : error.localizedDescription }
    }

    func pay(_ client: ServiceClient, yuan: Int) {
        guard let card, !busy, !external else { return }
        let selected = method
        busy = true
        message = ""
        Task {
            defer { busy = false }
            do {
                let (api, latest) = try await CardService.info(client)
                guard latest.serial == card.serial else { throw ServiceMessage("校园卡信息已变化，请刷新后重试") }
                order = nil
                before = nil
                pending = true
                amount = ""
                let checkout = try await api.create(latest, yuan: yuan, method: selected)
                if selected == .wechat { order = checkout }
                else { before = (latest, yuan) }
                let url = try await checkout.destination(selected, transport: client.transport)
                external = await UIApplication.shared.open(url, options: [:])
                message = external ? "支付结果待确认，请返回后核对余额" : "无法打开支付应用，请检查是否已安装并核对支付记录"
            } catch let error as ServiceMessage {
                if order == nil && before == nil { pending = false }
                message = error.message
            } catch { message = pending ? "订单状态未知，请核对支付记录后再充值" : error.localizedDescription }
        }
    }
}

struct RechargeView: View {
    let client: ServiceClient
    @ObservedObject var model: RechargeModel
    @Environment(\.scenePhase) private var phase
    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                CampusHeader(title: "校园卡充值")
                ServiceSection(title: model.card?.label ?? "校园卡") {
                    Text("余额  " + (model.card?.balance.map { "¥" + $0 } ?? "—")).font(HUNAUTypography.titleLarge)
                    Button("刷新余额") { Task { await model.refresh(client) } }
                }
                HStack {
                    ForEach(PayMethod.allCases, id: \.self) { option in
                        let active = model.method == option
                        let brand = option == .wechat ? Color.green : Color.blue
                        let inactive = option == .wechat
                            ? Color(hex: 0xE9F7E9)
                            : Color(hex: 0xEAF2FF)
                        Button { model.method = option } label: {
                            HStack(spacing: 6) {
                                Image(option == .wechat ? "wechat_pay" : "alipay")
                                    .renderingMode(active ? .template : .original)
                                    .resizable().scaledToFit().frame(width: 20, height: 20)
                                    .accessibilityHidden(true)
                                Text(option.title).font(HUNAUTypography.labelLarge)
                            }
                            .foregroundStyle(active ? Color.white : HUNAUColors.onSurface)
                            .frame(maxWidth: .infinity, minHeight: 40)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(active ? brand : inactive)
                        .accessibilityAddTraits(active ? .isSelected : [])
                    }
                }
                RechargeControls(amount: $model.amount, account: model.card?.label ?? "", source: model.method.title,
                                 ready: model.card != nil && !model.external) { model.pay(client, yuan: $0) }
                Text("单次充值金额不可大于1000元").font(.footnote).foregroundStyle(.secondary)
                if model.busy { ProgressView() }
                if !model.message.isEmpty { Text(model.message) }
            }.padding(16).disabled(model.busy)
        }
        .navigationBarBackButtonHidden(model.busy && model.card != nil)
        .task { await model.refresh(client, returned: model.external) }
        .onChange(of: phase) { phase in
            if phase == .active && model.external { Task { await model.refresh(client, returned: true) } }
        }
    }
}
