import SwiftUI
import Foundation

nonisolated struct Trade: Identifiable, Sendable {
    let id = UUID()
    let merchant, amount, time: String
    var type: String
    static let building = try! NSRegularExpression(pattern: #"(?:丰泽?|东湖?|芷兰?|金岸?|研究生|宿舍|学生)?(?:公寓)?[0-9一二三四五六七八九十]+[A-Za-z东西南北]?(?:号?栋|号楼)|(?:丰泽|东湖|芷兰|金岸|研究生)公寓\d+"#)

    static func parse(_ value: Any?) -> [Trade] {
        let rows = value as? [CampusJSON] ?? (value as? CampusJSON)?.values.compactMap { $0 as? [CampusJSON] }.first ?? []
        return rows.map {
            Trade(merchant: $0.field("mername","mercname","merchantName"), amount: $0.field("txamt","amount"),
                  time: $0.field("txdate","paytime","time"), type: $0.field("tradeType","tradetype","type","txtype"))
        }
    }
    var value: Decimal? {
        let text = amount.filter { !"￥¥,".contains($0) }.serviceTrim
        guard text.range(of: #"^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$"#, options: .regularExpression) != nil else { return nil }
        return Decimal(string: text, locale: Locale(identifier: "en_US_POSIX"))
    }
    mutating func classify(_ value: Decimal?) -> String {
        let name = merchant.filter { !$0.isWhitespace }
        let group: String
        if name.contains("无锡瑞泰缴费") { group = "power" }
        else if name.contains("食堂") { group = "food" }
        else if Self.building.firstMatch(in: name, range: NSRange(location: 0, length: name.utf16.count)) != nil { group = "water" }
        else { group = "other" }
        if (name.contains("微信支付") || name.contains("支付宝支付")) && name.contains("充值") { type = "2" }
        else if !["1","2","3","4"].contains(type) {
            if name.contains("转账") { type = "4" }
            else if name.contains("补助") { type = "3" }
            else if name.contains("充值") && group == "other" { type = "2" }
            else { type = group != "other" || (value ?? 0) < 0 ? "1" : "" }
        }
        return group
    }
}

nonisolated struct TradeStats: Sendable {
    static let filters = ["-1","1","2","water","power","food","3","4"]
    static let labels = ["-1":"全部","1":"全部消费","2":"充值","water":"热水消费","power":"电费缴费","food":"食品消费","3":"补助","4":"转账","other":"其他消费"]
    static let awards = ["food":"老吃家 · 干饭这件事，你是专业的。","water":"水龙王 · 农大的热水事业离不开你。","power":"供电局VIP · 宿舍的光明由你守护。"]
    private var groups = [String:[Trade]]()
    private var totals = [String:Decimal]()
    private(set) var winner: String?
    private(set) var daily: Decimal = 0
    func records(_ key: String) -> [Trade] { groups[key] ?? [] }
    func sum(_ key: String) -> Decimal { totals[key] ?? 0 }
    init(_ rows: [Trade], begin: Date, end: Date) {
        var counts = [String:Int]()
        for var trade in rows {
            let value = trade.value
            let group = trade.classify(value)
            groups["-1",default:[]].append(trade)
            let kind = trade.type
            if kind.isEmpty { continue }
            groups[kind,default:[]].append(trade)
            if kind == "1" { groups[group,default:[]].append(trade) }
            guard let value else { continue }
            if kind == "1" && value < 0 {
                totals[group,default:0] -= value
                totals[kind,default:0] -= value
                counts[group,default:0] += 1
            } else if kind == "2" { totals[kind,default:0] += value }
        }
        for key in ["food","water","power"] where sum(key) > 0 {
            let old = winner ?? ""
            if sum(key) > sum(old) || (sum(key) == sum(old) && counts[key,default:0] > counts[old,default:0]) { winner = key }
        }
        let c = SchoolDate.calendar
        let days = (c.dateComponents([.day], from: c.startOfDay(for: begin), to: c.startOfDay(for: end)).day ?? 0) + 1
        var average = sum("1") / Decimal(max(1, days))
        NSDecimalRound(&daily, &average, 2, .plain)
    }
}

nonisolated extension CardService {
    func transactions(_ begin: Date, _ end: Date) async throws -> TradeStats {
        let from = url("/selftrade/openQueryCardSelfTrade","&displayflag=1&id=4")
        _ = try await page(from)
        let fields: CampusJSON = ["beginDate":SchoolDate.text(begin, day:true),"endDate":SchoolDate.text(end, day:true),
                                  "tradeType":"-1","openid":openID]
        guard let obj = try await post("/selftrade/queryCardSelfTradeList", fields, from: from) as? CampusJSON,
              obj.flag("success") == true else { throw CampusError.sessionExpired }
        return TradeStats(Trade.parse(obj["resultData"]), begin: begin, end: end)
    }
}

private struct TradeFilter: Equatable {
    var begin = SchoolDate.calendar.startOfDay(for: Date().addingTimeInterval(-6 * 86400))
    var end = SchoolDate.calendar.startOfDay(for: Date())
    var type = "-1"

    mutating func range(_ days: Int?) {
        let c = SchoolDate.calendar
        end = c.startOfDay(for: Date())
        if let days { begin = c.date(byAdding: .day, value: days, to: end) ?? end }
        else { begin = c.dateInterval(of: .month, for: end)?.start ?? end }
    }
}

struct TransactionsView: View {
    let client: ServiceClient
    @State private var begin = SchoolDate.calendar.startOfDay(for: Date().addingTimeInterval(-6 * 86400))
    @State private var end = SchoolDate.calendar.startOfDay(for: Date())
    @State private var type = "-1"
    @State private var expanded = false
    @State private var stats: TradeStats?
    @State private var failure = ""
    @State private var refresh = 0

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                CampusHeader(title: "消费记录")
                HStack {
                    VStack(alignment: .leading) {
                        Text(TradeStats.labels[type] ?? "").font(.headline)
                        Text("\(SchoolDate.text(begin, day:true)) 至 \(SchoolDate.text(end, day:true))").font(.subheadline)
                    }
                    Spacer()
                    RecordFilter(title: "筛选消费", current: TradeFilter(begin: begin, end: end, type: type),
                                 defaults: TradeFilter(), apply: {
                        begin = $0.begin
                        end = $0.end
                        type = $0.type
                    }) { draft in
                        Section("日期范围") {
                            HStack {
                                Button("今天") { draft.wrappedValue.range(0) }
                                Button("近7天") { draft.wrappedValue.range(-6) }
                                Button("本月") { draft.wrappedValue.range(nil) }
                            }.buttonStyle(.bordered)
                            DatePicker("开始日期", selection: draft.begin, in: ...draft.wrappedValue.end, displayedComponents: .date)
                            DatePicker("结束日期", selection: draft.end, in: draft.wrappedValue.begin...Date(), displayedComponents: .date)
                        }
                        FilterOptions(title: "交易类型", keys: TradeStats.filters + ["other"],
                                      labels: TradeStats.labels, selection: draft.type)
                    }
                    Button { refresh += 1 } label: {
                        Image(systemName: "arrow.clockwise").frame(width: 44, height: 44)
                    }.accessibilityLabel("刷新记录")
                }
                if let stats {
                    let rows = stats.records(type)
                    if !rows.isEmpty {
                        summary(stats)
                        Text("\(TradeStats.labels[type] ?? "") · \(rows.count) 笔")
                    }
                    ForEach(rows) { row in
                        HStack {
                            VStack(alignment: .leading) {
                                Text(row.merchant.or("校园卡交易")).font(HUNAUTypography.titleMedium)
                                Text([TradeStats.labels[row.type] ?? "",row.time].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption)
                            }
                            Spacer()
                            Text(row.amount.or("—")).font(HUNAUTypography.titleLarge)
                        }.padding(16).campusGlass()
                    }
                } else if !failure.isEmpty {
                    Text(failure)
                    Button("重新查询") { refresh += 1 }
                } else { ProgressView() }
            }.padding(16)
        }
        .recordEmpty(stats?.records(type).isEmpty == true, "receipt", "暂无交易")
        .environment(\.timeZone, SchoolDate.calendar.timeZone)
        .task(id: "\(begin)-\(end)-\(refresh)") {
            let first = begin, last = end
            stats = nil
            failure = ""
            do {
                let value = try await CardService.read(client) { try await $0.transactions(first, last) }
                try Task.checkCancellation()
                stats = value
            } catch { if !Task.isCancelled { failure = error.localizedDescription } }
        }
    }

    private func money(_ amount: Decimal) -> String {
        "¥" + amount.formatted(.number.precision(.fractionLength(2)))
    }
    private func summary(_ stats: TradeStats) -> some View {
        ServiceSection(title: "本期支出") {
            DisclosureGroup(isExpanded: $expanded) {
                if let key = stats.winner {
                    HStack(spacing: 12) {
                        Image(key == "food" ? "meal" : key == "water" ? "service_water" : "service_bolt")
                            .resizable().renderingMode(.template).scaledToFit().frame(width: 40, height: 40)
                            .foregroundStyle(awardColor(key))
                        VStack(alignment: .leading, spacing: 3) {
                            Text("本期称号").font(.caption2).foregroundStyle(HUNAUColors.onSurfaceVariant)
                            Text(awardTitle(key)).font(HUNAUTypography.titleMedium).foregroundStyle(awardColor(key))
                            Text(TradeStats.awards[key] ?? "").font(.footnote)
                        }
                    }.padding(.vertical, 8)
                }
                ForEach(["food","water","power","other"], id: \.self) { key in
                    Button { type = type == key ? "-1" : key } label: {
                        let total = stats.sum("1")
                        let amount = stats.sum(key)
                        let ratio = total == 0 ? 0 : min(1, max(0, (amount as NSDecimalNumber).doubleValue / (total as NSDecimalNumber).doubleValue))
                        HStack(spacing: 12) {
                            Text(TradeStats.labels[key] ?? "").foregroundStyle(type == key ? awardColor(key) : HUNAUColors.onSurface)
                            Capsule().fill(awardColor(key).opacity(0.14)).frame(height: 7)
                                .overlay(alignment: .leading) {
                                    GeometryReader { proxy in
                                        Capsule().fill(awardColor(key)).frame(width: proxy.size.width * ratio)
                                    }
                                }
                            Text(money(amount)).font(HUNAUTypography.labelLarge).frame(minWidth: 72, alignment: .trailing)
                        }.frame(minHeight: 44)
                    }
                }
            } label: {
                HStack {
                    Text(money(stats.sum("1"))).font(.title3)
                    Spacer()
                    if expanded { Text("\(stats.records("-1").count) 笔").font(HUNAUTypography.labelLarge) }
                }
            }
            Text("日均支出 \(money(stats.daily))    充值 \(money(stats.sum("2")))").font(.footnote)
        }
    }

    private func awardTitle(_ key: String) -> String {
        TradeStats.awards[key]?.components(separatedBy: " · ").first ?? ""
    }

    private func awardColor(_ key: String) -> Color {
        switch key {
        case "food": return Color(hex: 0xA23D06)
        case "water": return Color(hex: 0x006486)
        case "power": return Color(hex: 0x855800)
        default: return HUNAUColors.onSurfaceVariant
        }
    }
}
