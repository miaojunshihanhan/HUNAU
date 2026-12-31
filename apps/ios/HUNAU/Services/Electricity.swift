import SwiftUI
import Foundation

nonisolated struct Meter: Identifiable, Hashable, Sendable {
    let area, building, id, name, type: String
    var label: String { [area,building,name].joined(separator: " · ") }
    // Ignore a building prefix and a trailing bed/meter suffix, e.g. 东湖6栋-302-1.
    private let roomNumber: Int?
    init(area: String, building: String, id: String, name: String, type: String) {
        self.area = area
        self.building = building
        self.id = id
        self.name = name
        self.type = type
        let label = name.hasPrefix(building) ? String(name.dropFirst(building.count)) : name
        let digits = label.folding(options: .widthInsensitive, locale: nil).split { !$0.isASCII || !$0.isNumber }
        let number = digits.first { (3...4).contains($0.count) } ?? digits.first
        roomNumber = number.flatMap { Int($0) }
    }
    var floor: Int {
        guard let n = roomNumber, n > 0 else { return MeterPicker.other }
        if (100...9999).contains(n) { return n / 100 }
        return String(n).first?.wholeNumberValue ?? MeterPicker.other
    }
    static func roomOrder(_ a: Meter, _ b: Meter) -> Bool {
        let lhs = a.roomNumber ?? Int.max, rhs = b.roomNumber ?? Int.max
        return lhs == rhs ? a.name.localizedStandardCompare(b.name) == .orderedAscending : lhs < rhs
    }
    var fields: CampusJSON { ["schoolid":area,"buildingid":building,"roomid":id,"factorycode":"E013","mertype":type] }
    private static let suffix = #"[\s（(]*(照明|空调)[）)]?\s*$"#
    static func campus(_ area: String) -> String {
        area.replacingOccurrences(of: suffix, with: "", options: .regularExpression).serviceTrim.or(area)
    }
    static func usage(_ area: String) -> String { area.captures(suffix).first?[1] ?? "" }
    static func sameVariant(_ left: String, _ right: String) -> Bool {
        let leftUsage = usage(left), rightUsage = usage(right)
        guard campus(left) == campus(right) else { return false }
        if leftUsage.isEmpty { return rightUsage == "照明" }
        return leftUsage == rightUsage
    }
    private static let lightingToAC = [
        "丰泽公寓": [
            "丰3栋A": "丰泽3A栋",
            "丰3栋B": "丰泽3B栋",
            "丰3栋C": "丰泽3C栋",
            "丰4栋北": "丰泽4北栋",
            "丰4栋南": "丰泽4南栋",
            "丰泽5栋": "丰泽5栋",
            "丰6栋北": "丰泽6栋北空调",
            "丰6栋南": "丰泽6栋南空调",
            "丰7栋北": "丰泽7北栋",
            "丰7栋南": "丰泽7南栋",
        ],
        "东湖公寓": [
            "东湖1栋北": "东湖1栋北",
            "东湖1栋南": "东湖1栋南",
            "东湖2栋北": "东湖2栋北",
            "东湖2栋南": "东湖2栋南",
            "东湖3栋": "东湖3栋",
            "东湖4栋": "东湖4栋",
            "东湖5栋": "东湖5栋",
            "东湖6栋": "东湖6栋",
        ],
        "金岸公寓": [
            "金1栋": "金岸1栋",
            "金2栋": "金岸2栋",
            "金3栋": "金岸3栋",
            "金4栋": "金岸4栋空调",
            "金5栋": "金岸5栋空调",
            "金6栋": "金岸6栋",
            "金7栋": "金岸7栋空调",
            "金8栋": "金岸8栋",
            "金9栋": "金岸9栋",
        ],
        "芷兰公寓": [
            "芷兰6栋": "芷兰6栋",
            "芷兰7栋": "芷兰7栋",
            "芷兰8栋": "芷兰8栋",
            "芷兰9栋": "芷兰9栋",
            "芷兰10栋": "芷兰10栋",
            "芷兰11栋": "芷兰11栋",
            "芷兰12栋": "芷兰12栋",
            "芷兰13栋": "芷兰13栋",
            "芷兰14栋": "芷兰14栋",
            "芷兰15栋": "芷兰15栋",
            "芷兰16栋": "芷兰16栋",
            "芷兰17栋": "芷兰17栋",
            "研究生公寓18栋北楼": "芷兰18栋北楼",
            "研究生公寓18栋南楼": "芷兰18栋南楼",
        ],
    ]
    func destination(_ target: String) -> String? {
        guard let map = Self.lightingToAC[Self.campus(target)] else { return building }
        if Self.usage(target) == "空调" { return map[building] }
        return map.first { $0.value == building }?.key
    }
    var stored: String {
        guard let data = try? JSONEncoder().encode([area,building,id,name,type]) else { return "" }
        return String(decoding: data, as: UTF8.self)
    }
    static func restore(_ value: String?) -> Meter? {
        guard let value, let a = try? JSONDecoder().decode([String].self, from: Data(value.utf8)), a.count == 5 else { return nil }
        return Meter(area: a[0], building: a[1], id: a[2], name: a[3], type: a[4])
    }
}

// A campus index and a floor number must never share a SwiftUI identity.
nonisolated struct MeterPicker: Hashable {
    static let other = Int.max
    let area, building: String
    let floor: Int?

    nonisolated enum Choice: Hashable {
        case campus(String), building(String), floor(Int), room(Meter)

        var title: String {
            switch self {
            case .campus(let area): return Meter.campus(area)
            case .building(let name): return name
            case .floor(let number): return number == MeterPicker.other ? "其他宿舍" : "\(number)楼"
            case .room(let room): return room.name
            }
        }
    }

    func choices(catalog: [String], buildings: [String], rooms: [Meter]) -> [Choice] {
        if area.isEmpty {
            var seen = Set<String>()
            return catalog.compactMap { candidate in
                let campus = Meter.campus(candidate)
                guard seen.insert(campus).inserted else { return nil }
                let lighting = catalog.first { Meter.campus($0) == campus && Meter.usage($0) == "照明" }
                return .campus(lighting ?? candidate)
            }
        }
        if building.isEmpty {
            var seen = Set<String>()
            return buildings.filter { seen.insert($0).inserted }.map(Choice.building)
        }
        let current = rooms.filter { $0.area == area && $0.building == building }
        guard let floor else { return Set(current.map(\.floor)).sorted().map(Choice.floor) }
        var seen = Set<Meter>()
        return current.filter { $0.floor == floor && seen.insert($0).inserted }.map(Choice.room)
    }
}

nonisolated extension CardService {
    func meterRows(_ path: String, _ key: String, _ params: CampusJSON = [:]) async throws -> [CampusJSON] {
        var fields = params
        fields["factorycode"] = "E013"
        let value = try await post("/channel/" + path, fields)
        if let rows = value as? [CampusJSON] { return rows }
        guard let obj = value as? CampusJSON else { throw CampusError.invalidResponse }
        let nested = obj["resultData"] as? CampusJSON
        if let rows = nested?[key] as? [CampusJSON] ?? nested?[key.lowercased()] as? [CampusJSON] { return rows }
        if let rows = obj["resultData"] as? [CampusJSON] ?? obj["data"] as? [CampusJSON] { return rows }
        throw ServiceMessage("未获取到宿舍列表")
    }
    func rooms(_ area: String, _ building: String) async throws -> [Meter] {
        let rows = try await meterRows("queryRoomList","roomList",["schoolid":area,"buildingid":building])
        return rows.compactMap {
            let name = $0.field("roomname","roomid","name","id")
            guard !name.isEmpty else { return nil }
            return Meter(area: area, building: building, id: $0.field("roomid","id").or(name), name: name, type: $0.field("mertype").or("yk"))
        }
    }
    func balance(_ room: Meter) async throws -> String {
        guard let obj = try await post("/channel/queryEleAccDetail", room.fields) as? CampusJSON else { throw CampusError.invalidResponse }
        let result = obj["resultData"] as? CampusJSON ?? obj
        let amount = result.field("eledetail","balance","elebalance","syje","ye","remainElec","remainelec","restmoney","elec_balance")
        guard !amount.isEmpty else { throw ServiceMessage("未获取到余额") }
        return amount
    }

    func payElectricity(_ room: Meter, serial: String, yuan: Int) async throws {
        guard yuan > 0, !serial.isEmpty else { throw CampusError.invalidResponse }
        var ele = room.fields
        ele.removeValue(forKey: "mertype")
        _ = try await post("/myaccount/userlastbind", ["idserial":serial,"eleinfo":ele,"payinfo":["elepayWay":"2"]])
        var trade = room.fields
        trade.merge(["openid":openID,"idserial":serial,"payWay":"2","payamt":String(yuan)]) { _, new in new }
        do {
            guard let result = try await post("/elepay/createPreThirdTrade", trade) as? CampusJSON,
                  result.flag("success") == true || result.field("code") == "0" else { throw CampusError.invalidResponse }
        } catch let rejection as ServiceMessage { throw rejection }
        catch { throw ServiceMessage("充值结果待核实，请刷新余额") }
    }
}

struct ElectricityView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment
    let client: ServiceClient
    @StateObject private var action = ServiceAction()
    @State private var meter: Meter?
    @State private var area = ""
    @State private var building = ""
    @State private var balance = ""
    @State private var amount = ""
    @State private var catalog = [String]()
    @State private var buildings = [String]()
    @State private var rooms = [Meter]()
    @State private var floor: Int?
    @State private var restored = false
    @State private var paying = false

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                CampusHeader(title: "宿舍电费")
                ServiceSection(title: [Meter.campus(area),building,meter?.name ?? ""].filter { !$0.isEmpty }.joined(separator: " · ").or("选择园区")) {
                    if let meter {
                        HStack {
                            ForEach(catalog.filter { Meter.campus($0) == Meter.campus(meter.area) && !Meter.usage($0).isEmpty }, id: \.self) { target in
                                let selected = Meter.sameVariant(meter.area, target)
                                Button(Meter.usage(target)) { switchMeter(meter, target) }
                                    .buttonStyle(.borderedProminent)
                                    .tint(selected ? HUNAUColors.action : HUNAUColors.glassTint)
                                    .foregroundStyle(selected ? Color.white : HUNAUColors.onSurface)
                                    .disabled(action.busy)
                            }
                        }
                        let value = balance.trimmingCharacters(in: CharacterSet(charactersIn: "¥￥ "))
                        Text(value.isEmpty ? "余额  —" : "余额  ¥\(value)").font(HUNAUTypography.titleLarge)
                        Button("更换宿舍") { select("", "") }
                    } else { chooser }
                    Button("刷新", action: refresh)
                }
                if let meter {
                    RechargeControls(amount: $amount, account: meter.label, source: "校园卡余额", ready: !balance.isEmpty) { yuan in
                        pay(meter, yuan)
                    }
                }
                ServiceFeedback(action: action)
            }.padding(16).disabled(action.busy)
        }
        .serviceFailure(action.failure)
        .navigationBarBackButtonHidden(paying)
        .onAppear {
            guard !restored else { return }
            restored = true
            meter = Meter.restore(environment.localStore.room(account: client.session.account))
            area = meter?.area ?? ""
            building = meter?.building ?? ""
            refresh()
        }
    }

    @ViewBuilder private var chooser: some View {
        let picker = MeterPicker(area: area, building: building, floor: floor)
        if !area.isEmpty { Button("重选园区") { select("", "") } }
        if !building.isEmpty { Button("重选楼栋") { select(area, "") } }
        if let number = floor {
            Button(MeterPicker.Choice.floor(number).title + " · 重选楼层") { floor = nil }
        } else if !building.isEmpty {
            Text("选择楼层").font(HUNAUTypography.titleMedium)
        }
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 88))]) {
            ForEach(picker.choices(catalog: catalog, buildings: buildings, rooms: rooms), id: \.self) { choice in
                Button(choice.title) {
                    switch choice {
                    case .campus(let campus): select(campus, "")
                    case .building(let block): select(area, block)
                    case .floor(let number): floor = number
                    case .room(let room): select(area, building, room)
                    }
                }
            }
        }
        .id(picker)
        .buttonStyle(.bordered)
    }

    private func select(_ campus: String, _ block: String, _ room: Meter? = nil) {
        area = campus
        building = block
        meter = room
        rooms = []
        buildings = []
        floor = nil
        balance = ""
        amount = ""
        refresh()
    }
    private func refresh() {
        let a = area, b = building
        action.run {
            if let meter { try await update(meter) }
            if meter != nil && !catalog.isEmpty { return }
            if a.isEmpty || meter != nil {
                catalog = try await CardService.read(client) {
                    try await $0.meterRows("getXiaoQuList","schoolList").map { $0.field("xiaoqu","schoolname","schoolid","name","id") }.filter { !$0.isEmpty }
                }
                if catalog.isEmpty { action.message = "暂无可选项" }
            } else if b.isEmpty {
                buildings = try await CardService.read(client) {
                    try await $0.meterRows("queryBuildingList","buildingList",["schoolid":a])
                        .map { $0.field("buildingname","buildname","buildingid","buildid","name","id") }.filter { !$0.isEmpty }
                }
                if buildings.isEmpty { action.message = "暂无可选项" }
            } else {
                rooms = try await CardService.read(client) { try await $0.rooms(a, b) }.sorted(by: Meter.roomOrder)
                if let selected = floor, !rooms.contains(where: { $0.floor == selected }) { floor = nil }
                if rooms.isEmpty { action.message = "暂无可选项" }
            }
        }
    }
    private func update(_ room: Meter) async throws {
        balance = try await CardService.read(client) { try await $0.balance(room) }
        environment.localStore.saveRoom(account: client.session.account, value: room.stored)
        meter = room
        area = room.area
        building = room.building
    }
    private func switchMeter(_ current: Meter, _ target: String) {
        guard !Meter.sameVariant(current.area, target) else { return }
        action.run {
            guard let block = current.destination(target) else { throw ServiceMessage("该楼栋没有对应的\(Meter.usage(target))电表") }
            let matches = try await CardService.read(client) { try await $0.rooms(target, block) }.filter { $0.name == current.name }
            guard matches.count == 1 else { throw ServiceMessage("未找到该宿舍对应的电表") }
            try await update(matches[0])
            amount = ""
        }
    }
    private func pay(_ room: Meter, _ yuan: Int) {
        action.run {
            paying = true
            defer { paying = false }
            let (api, card) = try await CardService.info(client, requireSerialInput: true)
            amount = ""
            balance = ""
            try await api.payElectricity(room, serial: card.serial, yuan: yuan)
            action.message = "充值成功"
            do { try await update(room) }
            catch { action.message = "充值成功，余额刷新失败，请手动刷新核对" }
        }
    }
}
