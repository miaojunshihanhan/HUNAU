import SwiftUI
import Combine
import QuartzCore

private struct BookingSummary {
    let number:String
    let place:String
    let slot:LibrarySlot
    var cancelling = false
}

private struct LibraryPrompt {
    let title:String
    let text:String
    var booking:BookingSummary? = nil
    var detail:BookDetail? = nil
    var confirm:(() -> Void)?
}

@MainActor private final class LibraryModel: ObservableObject {
    let api:LibraryAPI
    @Published var tab = 0
    @Published var date = Date()
    @Published var hours = LibraryHours(day:"",times:[],advance:1,minimum:0,maximum:0,pauses:[])
    @Published var stage = 0
    @Published var mode = 0
    @Published var building = ""
    @Published var floor = ""
    @Published var selected = ""
    @Published var focus = ""
    @Published var query = ""
    @Published var slot = LibrarySlot(day:"",start:"",end:"")
    @Published var filter = LibraryModel.defaults
    static let defaults = Dictionary(uniqueKeysWithValues:LibraryAPI.levels.map { ($0,"") })
    @Published var current = [LibraryItem]()
    @Published var rooms = [LibraryItem]()
    @Published var history:[LibraryItem]?
    @Published var cursor = ""
    @Published var grid:LibraryGrid?
    @Published var room = LibraryItem()
    @Published var keyword = ""
    @Published var kind = "title"
    @Published var books = [LibraryItem]()

    @Published var count = 0
    @Published var page = 0
    @Published var busy = false
    @Published var writing = false
    @Published var errorText = ""
    @Published var prompt:LibraryPrompt? = nil
    @Published var feedback:CampusFeedback?
    private var task:Task<Void,Never>?
    init(_ client:ServiceClient) { api = LibraryAPI(client:client) }
    var ready:Bool { !busy && errorText.isEmpty }

    var visible:[LibraryItem] { rooms.filter { $0["firstLevelName"] == building && $0["secondLevelName"] == floor } }
    var dates:[String] {
        let days = min(366,max(0,Int(room["reserveBeforeDay"]) ?? hours.advance))
        return (0...days).map { LibraryAPI.format(Date().addingTimeInterval(Double($0)*86400)) }
    }
    func clearRoom() {
        if tab == 0,stage == 2,let requested { slot = requested }
        selected = ""; focus = ""; query = ""
        stage = 0; mode = 0; grid = nil; room = LibraryItem()
    }
    func close() {
        guard !writing else { return }
        prompt = nil
        task?.cancel()
        busy = false
        errorText = ""
        if history != nil { history = nil }
        else if stage == 2 && tab == 1 {
            stage = 1; selected = ""; focus = ""; mode = 0; query = ""
        } else {
            clearRoom()
            if tab == 1 && rooms.isEmpty { date = Date();refresh() }
        }
    }
    func cancelRead() {
        guard !writing else { return }
        task?.cancel();busy = false;errorText = ""
    }
    func changeTab(_ next:Int) {
        guard !writing,tab != next else { return }
        task?.cancel(); busy = false; errorText = ""
        clearRoom(); history = nil; tab = next; date = Date(); refresh()
    }
    private func run<T:Sendable>(_ load:@escaping @Sendable (LibraryAPI) async throws -> T,
                                 write:Bool = false, done:@escaping (T) -> Void) {
        guard !writing else { return }
        task?.cancel()
        busy = true
        writing = write
        errorText = ""
        let service = api
        task = Task {
            do {
                let value:T
                if write { value = try await load(service) }
                else { value = try await service.client.read { try await load(service) } }
                try Task.checkCancellation()
                busy = false
                writing = false
                done(value)
            } catch {
                guard !Task.isCancelled else { return }
                busy = false
                writing = false
                errorText = (error as? LibraryFailure)?.errorDescription ??
                    (write ? "结果待确认，请刷新核实" : error.localizedDescription)
                if !write,tab == 0,stage == 0,["暂无匹配座位","匹配座位已失效，请重新匹配"].contains(errorText) {
                    feedback = CampusFeedback(errorText,.failure)
                    errorText = ""
                }
                if write {
                    clearRoom()
                    feedback = CampusFeedback(errorText,.failure)
                }
            }
        }
    }

    func refresh() {
        if history != nil { records(); return }
        if tab == 2 { if !keyword.isEmpty { search() }; return }
        if stage == 2 {
            if tab == 1 { enter() }
            else {
                // 刷新匹配结果只重新检查当前房间，不退出结果页或重新分配座位。
                let id = room["roomId"],t = slot
                run({ try await $0.grid(id,t) }) { grid in
                    self.grid = grid
                    if !grid.seats.contains(where:{ $0.number == self.selected && $0.available }) {
                        self.errorText = "匹配座位已失效，请重新匹配"
                    }
                }
            }
            return
        }
        let quick = tab == 0
        if quick { clearRoom() }
        if stage == 0 { rooms = [] }
        let day = LibraryAPI.format(date)
        run({ try await $0.index(day,quick:quick) }) { value in
            self.current = value.0
            self.rooms = value.1
            self.hours = value.2
            let list = self.rooms
            if !list.contains(where:{ $0["firstLevelName"] == self.building }) {
                self.building = list.first?["firstLevelName"] ?? ""
            }
            let floors = list.filter { $0["firstLevelName"] == self.building }.map { $0["secondLevelName"] }
            if !floors.contains(self.floor) { self.floor = preferredFloor(floors) }
            if quick && !list.isEmpty {
                let previous = self.filter["firstLevelName"] ?? ""
                let venue = list.contains { $0["firstLevelName"] == previous } ? previous : ""
                let choices = list.filter { venue.isEmpty || $0["firstLevelName"] == venue }.map { $0["secondLevelName"] }
                let old = self.filter["secondLevelName"] ?? ""
                if venue != previous || (!old.isEmpty && !choices.contains(old)) {
                    self.filter = Self.defaults
                    self.filter["firstLevelName"] = venue
                }
            }
            if self.stage == 1 && !list.contains(where:{ $0["id"] == self.room["id"] }) {
                self.errorText = "该日期房间未开放"
            }
            let schedule = value.2
            if self.slot.day != schedule.day || !schedule.starts.contains(self.slot.start) || !schedule.ends(self.slot.start).contains(self.slot.end) {
                let start = schedule.starts.first ?? ""
                self.slot = LibrarySlot(day:schedule.day,start:start,end:schedule.ends(start).prefix(4).last ?? "")
            }
        }
    }
    func records(_ more:Bool = false) {
        let from = more ? cursor : "0"
        run({ try await $0.history(from) }) { value in
            self.history = (more ? self.history ?? [] : []) + value.0
            self.cursor = value.1
        }
    }

    func open(_ r:LibraryItem) {
        let t = slot
        run({ try await $0.grid(r["id"],t,live:false) }) {
            self.clearRoom(); self.room = r; self.stage = 1; self.grid = $0
            if !self.dates.contains(t.day) { self.date = Date(); self.refresh() }
        }
    }
    private func stillAvailable(_ t:LibrarySlot) -> Bool {
        if !t.expired && hours.starts.contains(t.start) && hours.ends(t.start).contains(t.end) { return true }
        feedback = CampusFeedback("时段已失效，请重新选择",.failure)
        return false
    }
    func enter() {
        guard stillAvailable(slot) else { return }
        let t = slot, id = room["id"]
        selected = ""; focus = ""; query = ""
        run({ try await $0.grid(id,t) }) {
            self.grid = $0; self.stage = 2; self.mode = $0.valid ? 0 : 2
        }
    }
    private var requested:LibrarySlot?
    func match() {
        let t = stage == 2 ? (requested ?? slot) : slot, scope = filter
        guard stillAvailable(t) else { return }
        requested = t
        // 重新匹配时保留当前结果页，成功后一次替换房间和座位。
        if stage != 2 { clearRoom() }
        run({ api -> (LibraryItem,LibrarySlot,LibraryGrid) in
            var row = try await api.match(scope,t)
            guard !row["roomId"].isEmpty,!row["seatNum"].isEmpty else { throw LibraryFailure("暂无匹配座位") }
            var actual = t
            if !row["startTime"].isEmpty { actual.start = LibraryAPI.clock(row["startTime"]) }
            if !row["endTime"].isEmpty { actual.end = LibraryAPI.clock(row["endTime"]) }
            let map = try await api.grid(row["roomId"],actual)
            let matches = map.seats.filter { LibraryAPI.normal($0.number) == LibraryAPI.normal(row["seatNum"]) }
            guard matches.count == 1,let seat = matches.first,seat.available else {
                throw LibraryFailure("匹配座位已失效，请重新匹配")
            }
            row.fields["seatNum"] = seat.number
            return (row,actual,map)
        }) { result in
            var row = result.0
            // 部分匹配响应只有房间编号，按编号补齐位置。
            if let detail = self.rooms.first(where:{ $0["id"] == row["roomId"] }) {
                for key in LibraryAPI.levels where row[key].isEmpty { row.fields[key] = detail[key] }
            }
            self.room = row; self.slot = result.1; self.grid = result.2
            self.selected = result.0["seatNum"]; self.focus = self.selected; self.stage = 2
        }
    }
    func ask(_ row:LibraryItem,_ number:String,_ t:LibrarySlot,_ quick:Bool = false) {
        let id = row[quick ? "roomId" : "id"]
        guard !id.isEmpty,!number.isEmpty else { errorText = "座位信息不完整"; return }
        prompt = LibraryPrompt(title:"确认预约",text:"",booking:BookingSummary(number:number,place:row.place,slot:t)) { [weak self] in
            self?.submit("预约") { try await $0.reserve(id,number,t,quick) }
        }
    }
    private func submit(_ title:String,_ perform:@escaping @Sendable (LibraryAPI) async throws -> Void) {
        run(perform,write:true) { _ in
            self.clearRoom()
            self.feedback = CampusFeedback(title+"成功")
            self.refresh()
        }
    }
    func action(_ row:LibraryItem,_ key:String,_ title:String) {
        if key == "cancel" {
            let day = Int64(row["startTime"]).flatMap { ms -> String? in
                guard ms > 0 else { return nil }
                return LibraryAPI.format(Date(timeIntervalSince1970:Double(ms)/1000))
            }
            let slot = LibrarySlot(day:day ?? "",start:LibraryAPI.clock(row["startTime"]),end:LibraryAPI.clock(row["endTime"]))
            let info = BookingSummary(number:row["seatNum"],place:row.place,slot:slot,cancelling:true)
            prompt = LibraryPrompt(title:title,text:"",booking:info) { [weak self] in
                self?.submit(title) { try await $0.action(key,row) }
            }
            return
        }
        let text = row.place+" · "+row["seatNum"]+" 号"+(key == "sign" ? "\n请在到馆后按馆方要求签到" : "")
        prompt = LibraryPrompt(title:title,text:text) { [weak self] in
            self?.submit(title) { try await $0.action(key,row) }
        }
    }
    func reset() { close(); books = []; count = 0; page = 0 }
    func search(_ next:Int = 1) {
        let q = keyword.trimmingCharacters(in:.whitespacesAndNewlines), type = kind
        guard !q.isEmpty else { return }
        run({ try await $0.search(q,type,next) }) { result in
            self.books = (next == 1 ? [] : self.books) + result.0
            self.count = result.0.isEmpty ? self.books.count : result.1
            self.page = next
        }
    }
    func detail(_ book:LibraryItem) {
        run({ try await $0.detail(book) }) { self.prompt = LibraryPrompt(title:book.title,text:"",detail:$0) }
    }
}
// 在同一页面切换内容，只有时段和选座步骤使用房间网格。
enum LibraryPage:Equatable {
    case home, history, time, match, seats

    var isResult:Bool { self == .match || self == .seats }
    var showsRoom:Bool { self == .time || isResult }
    var title:String {
        switch self {
        case .home: return "图书馆"
        case .history: return "预约记录"
        case .time: return "预约时段"
        case .match: return "匹配结果"
        case .seats: return "选择座位"
        }
    }
    init(tab:Int,stage:Int,history:Bool) {
        if history { self = .history }
        else if stage == 2 { self = tab == 0 ? .match : .seats }
        else if stage == 1 && tab == 1 { self = .time }
        else { self = .home }
    }
}

struct LibraryView: View {
    @StateObject private var m:LibraryModel
    init(client:ServiceClient) { _m = StateObject(wrappedValue:LibraryModel(client)) }

    var body:some View {
        LibraryPageView(m:m,page:LibraryPage(tab:m.tab,stage:m.stage,history:m.history != nil))
            .onAppear { if m.slot.day.isEmpty && !m.busy && m.stage == 0 && m.history == nil { m.refresh() } }
    }
}

private struct LibraryPageView:View {
    @ObservedObject var m:LibraryModel
    let page:LibraryPage
    @State private var full = false
    @State private var modelFraction:CGFloat = 0.36
    @FocusState private var searchingSeat:Bool
    @State private var endpoint = 0
    @State private var draft:LibrarySlot?
    @Environment(\.isPushedService) private var pushed
    @Environment(\.accessibilityReduceMotion) private var reduced
    private var inside:Bool { page != .home }
    private var blocked:Bool { m.writing || draft != nil || m.prompt != nil }
    private func back() {
        guard !blocked else { return }
        searchingSeat = false
        m.close()
    }
    private var backButton:some View {
        Button(action:back) {
            Image(systemName:"chevron.backward").font(.body.weight(.semibold))
        }.accessibilityLabel("返回").disabled(blocked)
    }
    @ViewBuilder private var actions:some View {
        if page == .home {
            CampusIconAction(label:"预约记录",action:{m.records()},enabled:!m.busy) {
                Image(systemName:"clock.arrow.circlepath").font(.title3)
            }
        }
        CampusRefreshAction(label:"刷新",enabled:!m.busy,action:m.refresh)
    }

    var body:some View {
        GeometryReader { geo in
            let h = geo.size.height
            let fraction:CGFloat = h < 420 ? 0.18 : modelFraction
            VStack(spacing:6) {
                if !full && !pushed {
                    HStack(spacing:0) {
                        if inside { backButton.frame(width:44,height:44) }
                        Text(page.title).font(.title2.bold())
                        Spacer()
                        actions
                    }
                }
                LibrarySeatView(map:page.showsRoom ? m.grid : nil,room:page.showsRoom ? m.room.place : "",
                                floor:m.tab == 1 ? m.floor : "",live:page.isResult,
                                flat:page.isResult && m.mode == 1,threeD:page.isResult && m.mode == 0,
                                selected:page.isResult ? m.selected : "",focus:page.isResult ? m.focus : "",full:$full) { n in
                    if page == .seats && !m.busy { m.selected = n }
                }
                .frame(height:full ? h : min(h*fraction,max(44,h-205)))
                .clipShape(RoundedRectangle(cornerRadius:20,style:.continuous))
                .campusGlass(radius:20)
                if !full {
                    if page == .home || page == .time {
                        CampusRecordTabs(folders:["快速预约","座位预约","馆藏查询"],
                            selected:Binding(get:{m.tab},set:m.changeTab),enabled:!m.writing)
                    }
                    progress
                    ScrollView {
                        LazyVStack(alignment:.leading,spacing:12) {
                            if page == .history {
                                let history = m.history ?? []
                                records(history,false)
                                if history.isEmpty && m.ready { empty("暂无预约") }
                                if !m.cursor.isEmpty { CampusGlassButton(label:"加载更多",action:{m.records(true)},enabled:!m.busy) }
                            } else if m.tab == 2 { catalog }
                            else {
                                if page == .home { records(m.current,true) }
                                if page.isResult { selection }
                                else if m.tab == 1 && page == .home { rooms }
                                else { times }
                            }
                        }
                    }.id("\(m.tab)-\(page)").scrollDismissesKeyboard(.interactively)
                    .safeAreaInset(edge:.bottom,spacing:0) {
                        if m.tab == 0 && page == .home {
                            CampusActionButton(label:"快速匹配",action:m.match,enabled:canEnter).padding(.vertical,8)
                        } else if page.isResult {
                            CampusActionButton(label:m.selected.isEmpty ? "请选择座位" : "确认预约 · "+m.selected+" 号",action:{
                                m.ask(m.room,m.selected,m.slot,m.tab == 0)
                            },enabled:m.ready && !m.selected.isEmpty)
                            .padding(.vertical,8)
                        }
                    }
                }
            }
            .animation(reduced ? nil : .easeInOut(duration:0.35),value:full)
        }
        .task(id:page.isResult) {
            // 只插值模型高度，列表随布局移动，避免新旧列表同时淡入淡出产生重影。
            let target:CGFloat = page.isResult ? 0.59 : 0.36
            let from = modelFraction
            guard !reduced,from != target else { modelFraction = target; return }
            let start = CACurrentMediaTime()
            let clock = LibraryDisplayClock()
            defer { clock.stop() }
            for await now in clock.ticks(60) {
                guard !Task.isCancelled else { return }
                let t = CGFloat(min(1,max(0,(now-start)/0.45)))
                modelFraction = from+(target-from)*t*t*(3-2*t)
                if t >= 1 { break }
            }
        }
        .padding(.horizontal,16)
        .hunauBackground()
        .toolbarBackground(.hidden,for:.navigationBar)
        .navigationTitle(page.title)
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(inside || full || m.writing)
        .toolbar {
            if pushed && inside && !full {
                ToolbarItem(placement:.navigationBarLeading) { backButton }
            }
            if pushed && !full {
                ToolbarItem(placement:.navigationBarTrailing) {
                    HStack(spacing:0) { actions }.disabled(draft != nil || m.prompt != nil)
                }
            }
        }
        .overlay(alignment:.leading) {
            // 只在页内步骤占用左侧留白，模型上的拖动仍用于旋转，首页保留系统侧滑。
            if inside && !full && !blocked {
                Color.clear.frame(width:16).contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance:12).onEnded { drag in
                        if drag.translation.width > 64 && drag.translation.width > abs(drag.translation.height) { back() }
                    })
            }
        }
        .overlay { modal }
        .campusFeedback($m.feedback,alignment:.top)
    }
    @ViewBuilder private var rooms:some View {
        let buildings = Set(m.rooms.map { $0["firstLevelName"] }).sorted()
        let floors = Set(m.rooms.filter { $0["firstLevelName"] == m.building }.map { $0["secondLevelName"] }).sorted { floorNumber($0) < floorNumber($1) }
        if buildings.count > 1 {
            FilterOptions(title:"馆舍",keys:buildings,labels:[:],selection:Binding(get:{m.building},set:{ name in
                m.cancelRead();m.building = name
                m.floor = preferredFloor(m.rooms.filter { $0["firstLevelName"] == name }.map { $0["secondLevelName"] })
            }))
        }
        if !floors.isEmpty { FilterOptions(title:"楼层",keys:floors,labels:["":"全部"],selection:Binding(get:{m.floor},set:{m.cancelRead();m.floor = $0})) }
        let list = m.visible
        ForEach(list.indices,id:\.self) { i in
            let r = list[i]
            Button { m.open(r) } label:{
                HStack {
                    VStack(alignment:.leading,spacing:8) {
                        Text(r["thirdLevelName"]).font(.headline)
                        Text([r["firstLevelName"],r["secondLevelName"],r["statusName"],r["openTime"]].filter { !$0.isEmpty }.joined(separator:" · ")).foregroundStyle(.secondary)
                    }
                    Spacer()
                    if !r["capacity"].isEmpty { Text(r["capacity"]+" 座") }
                    Image(systemName:"chevron.right")
                }.padding().campusGlass()
            }.buttonStyle(.plain).disabled(m.writing)
        }
        if list.isEmpty && m.ready { empty("暂无阅览室") }
    }
    private func dateLabel(_ key:String) -> String {
        guard let d = ISO8601DateFormatter().date(from:key+"T00:00:00+08:00") else { return "—" }
        var calendar = Calendar(identifier:.gregorian)
        calendar.timeZone = LibraryAPI.zone
        let day = calendar.component(.weekday,from:d)
        let title = calendar.isDateInToday(d) ? "今天" : calendar.isDateInTomorrow(d) ? "明天" : "周"+String(Array("日一二三四五六")[day-1])
        return title+" "+LibraryAPI.format(d,"M月d日")
    }
    @ViewBuilder private var times:some View {
        if m.tab == 1 { Text(m.room.place).font(.headline) }
        VStack(alignment:.leading,spacing:10) {
            Text(m.tab == 0 ? "预约日期 · "+dateLabel(m.slot.day) : "预约日期").font(.headline)
            if m.tab == 1 {
                ScrollView(.horizontal,showsIndicators:false) {
                    HStack(spacing:8) {
                        ForEach(m.dates,id:\.self) { d in
                            let active = d == LibraryAPI.format(m.date)
                            Button(dateLabel(d)) {
                                if !active,let date = ISO8601DateFormatter().date(from:d+"T00:00:00+08:00") {
                                    m.date = date; m.refresh()
                                }
                            }.buttonStyle(.plain).padding(.horizontal,12).frame(minHeight:44)
                            .foregroundStyle(active ? Color.white : HUNAUColors.primary)
                            .background(active ? HUNAUColors.action : Color.primary.opacity(0.05),in:Capsule())
                            .accessibilityAddTraits(active ? .isSelected : [])
                        }
                    }
                }
            }
            if !m.hours.starts.isEmpty && (m.tab == 0 || m.slot.day == LibraryAPI.format(m.date)) {
                HStack {
                    CampusGlassButton(label:"开始\n"+m.slot.start,action:{endpoint = 0;draft = m.slot},enabled:m.ready)
                    Text("至")
                    CampusGlassButton(label:"结束\n"+m.slot.end,action:{endpoint = 1;draft = m.slot},enabled:m.ready)
                }.multilineTextAlignment(.center)
                Text("共 "+m.slot.durationLabel).font(.subheadline).foregroundStyle(HUNAUColors.action)
            } else if m.ready { Text("暂无时段") }
        }.padding(14).frame(maxWidth:.infinity,alignment:.leading).campusGlass()
        if m.tab == 0 {
            ForEach(0..<3,id:\.self) { i in
                let key = LibraryAPI.levels[i]
                let options = m.rooms.filter { r in
                    LibraryAPI.levels.prefix(i).allSatisfy { (m.filter[$0] ?? "").isEmpty || m.filter[$0] == r[$0] }
                }.map { $0[key] }.filter { !$0.isEmpty }
                FilterOptions(title:["馆舍","楼层","阅览室"][i],keys:[""]+Set(options).sorted { i == 1 ? floorNumber($0) < floorNumber($1) : $0 < $1 },labels:["":"不限"],
                    selection:Binding(get:{m.filter[key] ?? ""},set:{ v in
                        if !m.rooms.isEmpty { m.cancelRead() }
                        m.filter[key] = v
                        for next in LibraryAPI.levels.dropFirst(i+1) { m.filter[next] = "" }
                    }))
            }
        }
        if m.tab == 1 { CampusActionButton(label:"进入选座",action:m.enter,enabled:canEnter) }
    }
    private var canEnter:Bool {
        m.ready && m.hours.starts.contains(m.slot.start) && m.hours.ends(m.slot.start).contains(m.slot.end)
    }
    private var roomSummary:some View {
        VStack(alignment:.leading,spacing:8) {
            if m.tab == 0 { HStack(spacing:10) {
                VStack(alignment:.leading,spacing:2) {
                    Text("待确认").font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
                    Text(m.selected+" 号").font(.title2.bold()).foregroundStyle(HUNAUColors.action)
                }
                Spacer(minLength:0)
                Button(action:m.match) {
                    HStack(spacing:6) {
                        Image(systemName:"arrow.clockwise")
                        Text("重新匹配")
                    }.font(.subheadline.weight(.medium)).foregroundStyle(HUNAUColors.primary)
                        .padding(.horizontal,14).frame(minHeight:48).campusGlass(radius:16)
                }.buttonStyle(CampusPressStyle(radius:16)).disabled(m.busy)
            }
            }
            HStack {
                Text(m.room[LibraryAPI.levels[0]]).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                Spacer(minLength:6)
                if !m.room[LibraryAPI.levels[1]].isEmpty {
                    Text(m.room[LibraryAPI.levels[1]]).font(.caption.bold())
                        .padding(.horizontal,10).padding(.vertical,4).campusGlass(radius:12)
                }
            }
            let name = m.room[LibraryAPI.levels[2]]
            Text(name.isEmpty ? "阅览室信息暂缺" : name).font(.title3.bold()).fixedSize(horizontal:false,vertical:true)
            Divider()
            ViewThatFits(in:.horizontal) {
                HStack(spacing:8) {
                    Text(dateLabel(m.slot.day)).font(.subheadline).fixedSize()
                    Spacer(minLength:0)
                    VStack(alignment:.trailing) { matchedTime }.fixedSize()
                }
                VStack(alignment:.leading,spacing:4) {
                    Text(dateLabel(m.slot.day)).font(.subheadline)
                    matchedTime
                }
            }
        }.padding(16).frame(maxWidth:.infinity,alignment:.leading).campusGlass()
    }
    @ViewBuilder private var matchedTime:some View {
        Text(m.slot.start+" – "+m.slot.end).font(.headline.monospacedDigit())
        Text("共 "+m.slot.durationLabel).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
    }
    @ViewBuilder private var selection:some View {
        roomSummary
        if m.tab == 1,let grid = m.grid {
            if grid.valid { CampusRecordTabs(folders:["立体","平面","列表"],selected:$m.mode) }
            let query = m.query.trimmingCharacters(in:.whitespacesAndNewlines)
            let matches = grid.seats.filter { query.isEmpty || $0.number.contains(query) }
            let hit = matches.first { $0.number == query } ?? (matches.count == 1 ? matches.first : nil)
            let canLocate = grid.valid && hit != nil && !query.isEmpty
            let locate: () -> Void = {
                guard canLocate,let hit else { return }
                searchingSeat = false
                m.focus = hit.number
                if m.mode == 2 { m.mode = 0 }
            }
            HStack(alignment:.center,spacing:10) {
                CampusTextField(text:$m.query,label:"寻找座位号")
                    .fixedSize(horizontal:false,vertical:true).focused($searchingSeat)
                    .submitLabel(.search).onSubmit(locate)
                CampusIconAction(label:"查找座位",action:locate,enabled:canLocate) {
                    Image(systemName:"magnifyingglass").font(.system(size:20,weight:.medium))
                }.padding(4).campusGlass(radius:28)
            }
            if matches.isEmpty { empty("暂无座位") }
            if m.mode == 2 {
                ForEach(matches.indices,id:\.self) { i in
                    let c = matches[i]
                    CampusGlassButton(label:c.number+" 号 · "+(c.available ? "可预约" : c.label),action:{
                        m.selected = c.number; m.focus = c.number
                    },enabled:c.available,checked:c.number == m.selected)
                }
            }
        }
    }
    @ViewBuilder private var progress:some View {
        if m.busy { ProgressView() }
        if !m.errorText.isEmpty {
            HStack { Text(m.errorText).foregroundStyle(.red); Button("刷新",action:m.refresh) }
        }
    }
    private func bookingDetails(_ info:BookingSummary) -> some View {
        let t = info.slot
        return VStack(alignment:.leading,spacing:8) {
            Text(info.number.isEmpty ? "座号暂缺" : info.number+" 号")
                .font(.title.bold()).foregroundStyle(info.cancelling ? HUNAUColors.onSurface : HUNAUColors.action)
            Text(info.place.isEmpty ? "阅览室信息暂缺" : info.place).font(.headline)
            Divider().padding(.vertical,4)
            Text("预约日期").font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
            Text(t.day.isEmpty ? "日期暂缺" : t.day).font(.body.monospacedDigit())
            Text("预约时段").font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
            let range = (t.start.isEmpty ? "—" : t.start)+" – "+(t.end.isEmpty ? "—" : t.end)
            let duration = !t.start.isEmpty && t.end > t.start ? "共 "+t.durationLabel : ""
            ViewThatFits(in:.horizontal) {
                HStack(spacing:12) {
                    Text(range).font(.headline.monospacedDigit())
                    Text(duration).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                }.fixedSize(horizontal:true,vertical:false)
                VStack(alignment:.leading) {
                    Text(range).font(.headline.monospacedDigit())
                    Text(duration).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                }
            }
            if info.cancelling {
                Text("取消后将释放该座位，重新预约时可能已被占用。")
                    .font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant).padding(.top,6)
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    @ViewBuilder private var modal:some View {
        if let p = m.prompt {
            ZStack {
                Color.black.opacity(0.18).ignoresSafeArea().onTapGesture { m.prompt = nil }
                CampusDialogCard {
                    VStack(spacing:16) {
                        Text(p.detail == nil ? p.title : "馆藏详情").font(.headline)
                        if let info = p.booking {
                            ViewThatFits(in:.vertical) {
                                bookingDetails(info).fixedSize(horizontal:false,vertical:true)
                                ScrollView { bookingDetails(info) }
                            }
                            HStack(spacing:16) {
                                Button(info.cancelling ? "保留预约" : "返回修改") { m.prompt = nil }
                                Spacer(minLength:0)
                                let confirm:() -> Void = { m.prompt = nil; p.confirm?() }
                                if info.cancelling {
                                    CampusActionButton(label:"确认取消",action:confirm,enabled:!m.busy,destructive:true)
                                        .fixedSize(horizontal:true,vertical:false)
                                } else {
                                    Button("确认预约",action:confirm).font(.headline).tint(HUNAUColors.action)
                                }
                            }.frame(minHeight:44)
                        } else {
                        ScrollView {
                            if let detail = p.detail {
                                bookDetails(p.title,detail).textSelection(.enabled)
                            } else { Text(p.text).frame(maxWidth:.infinity,alignment:.leading).textSelection(.enabled) }
                        }
                            .frame(maxHeight:340)
                        HStack {
                            if p.confirm != nil { Button("取消") { m.prompt = nil } }
                            Spacer()
                            Button(p.confirm == nil ? "关闭" : p.title) { m.prompt = nil; p.confirm?() }
                        }
                        }
                    }
                }.padding()
            }
        } else if let value = draft {
            ZStack {
                Color.black.opacity(0.18).ignoresSafeArea().onTapGesture { draft = nil }
                SlotEditor(slot:value,initial:endpoint,hours:m.hours,date:dateLabel(value.day),cancel:{ draft = nil }) { updated in
                    m.selected = ""; m.focus = ""; m.query = ""; m.mode = 0
                    m.slot = updated; draft = nil
                }
            }
        }
    }
    private func records(_ rows:[LibraryItem],_ active:Bool) -> some View {
        ForEach(rows.indices,id:\.self) { i in
            let r = rows[i]
            let status = r["status"]
            let labels = ["0":"待签到","1":"使用中","2":"已退座","3":"暂离","5":"弹性签到","7":"已结束"]
            let date = Date(timeIntervalSince1970:(Double(r["startTime"]) ?? 0)/1000)
            VStack(alignment:.leading,spacing:10) {
                Text(r.place).font(.headline)
                Text("座位 "+r["seatNum"]+" · "+(labels[status] ?? "其他")).foregroundStyle(HUNAUColors.primary)
                Text(LibraryAPI.format(date,"yyyy-MM-dd  HH:mm")+"–"+LibraryAPI.clock(r["endTime"]))
                if active {
                    HStack {
                        if status == "0" {
                            CampusActionButton(label:"取消预约",action:{ m.action(r,"cancel","取消预约") },
                                               enabled:m.ready,destructive:true)
                                .fixedSize(horizontal:true,vertical:false)
                        }
                        if ["0","5"].contains(status) { Button("签到") { m.action(r,"sign","签到") } }
                        if ["1","3","5"].contains(status) { Button("退座") { m.action(r,"signback","退座") } }
                    }.disabled(!m.ready).buttonStyle(.bordered)
                }
            }.frame(maxWidth:.infinity,alignment:.leading).padding().campusGlass()
        }
    }
    private func empty(_ text:String) -> some View {
        Color.clear.frame(height:180).recordEmpty(true,"books.vertical",text)
    }
    private func bookFields(_ rows:[BookDetail.Field]) -> some View {
        ForEach(rows.indices,id:\.self) { i in
            let (label,value) = rows[i]
            let key = ["馆藏","位置","索书","状态","借阅"].contains { label.contains($0) }
            HStack(alignment:.top,spacing:10) {
                if !label.isEmpty {
                    Text(label).foregroundStyle(.secondary).frame(width:78,alignment:.leading)
                }
                Text(value).fontWeight(key ? .semibold : .regular)
                    .foregroundStyle(key ? HUNAUColors.primary : Color.primary)
                    .frame(maxWidth:.infinity,alignment:.leading)
            }.font(.subheadline)
        }
    }
    private func bookDetails(_ title:String,_ detail:BookDetail) -> some View {
        VStack(alignment:.leading,spacing:10) {
            Text(title).font(.headline)
            if !detail.fields.isEmpty {
                Text("书目资料").font(.subheadline.bold())
                bookFields(detail.fields)
            }
            if !detail.copies.isEmpty { Text("馆藏信息").font(.headline) }
            ForEach(detail.copies.indices,id:\.self) { index in
                Divider()
                bookFields(detail.copies[index])
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    @ViewBuilder private var catalog:some View {
        CampusTextField(text:$m.keyword,label:"检索馆藏").onChange(of:m.keyword) { _ in m.reset() }
        FilterOptions(title:"检索字段",keys:["title","author","isbn"],labels:["title":"书名","author":"作者","isbn":"ISBN"],
                      selection:$m.kind).onChange(of:m.kind) { _ in m.reset() }
        CampusActionButton(label:"查询",action:{ m.search() },enabled:!m.busy && !m.keyword.isEmpty)
        if m.count > 0 { Text("共 \(m.count) 条结果") }
        ForEach(m.books.indices,id:\.self) { i in
            let v = m.books[i]
            Button { m.detail(v) } label: {
                HStack(spacing:10) {
                    VStack(alignment:.leading,spacing:6) {
                        Text(v.title).font(.headline).fixedSize(horizontal:false,vertical:true)
                        let lines = v.info.split(separator:"\n").map(String.init)
                        ForEach(lines.indices,id:\.self) { j in
                            let line = lines[j]
                            if line.hasPrefix("索书号") {
                                Text(line).font(.subheadline.bold()).foregroundStyle(HUNAUColors.primary)
                            } else {
                                Text(line).font(line.hasPrefix("ISBN") ? .caption : .subheadline).foregroundStyle(.secondary)
                            }
                        }
                    }.frame(maxWidth:.infinity,alignment:.leading)
                    Image(systemName:"chevron.right").foregroundStyle(.secondary)
                }.padding().campusGlass()
            }.buttonStyle(.plain).disabled(m.busy)
        }
        if m.books.count < m.count { CampusGlassButton(label:"加载更多",action:{m.search(m.page+1)},enabled:!m.busy) }
        if m.ready && m.page > 0 && m.books.isEmpty { empty("暂无馆藏") }
    }
}

private struct SlotEditor:View {
    @State var slot:LibrarySlot
    let initial:Int
    let hours:LibraryHours
    let date:String
    let cancel:() -> Void
    let apply:(LibrarySlot) -> Void
    @State private var endpoint = 0
    @State private var hour = ""
    @State private var expired = false
    @State private var preferredLength = 0
    @FocusState private var typing:Bool
    private var time:String { endpoint == 0 ? slot.start : slot.end }
    private var error:String {
        guard let h = Int(hour),(0...23).contains(h) else { return "请输入 00–23 的小时" }
        if expired || slot.expired { return "开始时间已过，请重新选择" }
        if !hours.starts.contains(slot.start) { return "开始时间不在可预约时段内" }
        if slot.end <= slot.start { return "结束时间须晚于开始时间" }
        return hours.ends(slot.start).contains(slot.end) ? "" : "请检查开放时间、预约时长和暂停时段"
    }
    private func select(_ index:Int) {
        typing = false
        endpoint = index
        hour = String((index == 0 ? slot.start : slot.end).prefix(2))
    }
    private func update(_ next:String) {
        if endpoint == 1 {
            slot.end = next
            if hours.ends(slot.start).contains(next) {
                preferredLength = LibrarySlot.minutes(next)-LibrarySlot.minutes(slot.start)
            }
            return
        }
        // 键盘逐位输入时保留原始时长，跳过无效中间值。
        let length = preferredLength
        slot.start = next
        expired = false
        guard hours.times.contains(next) else { return }
        let valid = hours.ends(next)
        if let target = slot.target(length),valid.contains(target) { slot.end = target }
        else if let first = valid.first { slot.end = first }
    }
    private func step(_ isHour:Bool,_ delta:Int) {
        typing = false
        let h = Int(time.prefix(2)) ?? 0
        hour = String(format:"%02d",isHour ? (h+delta+24)%24 : h)
        update(hour + (isHour ? String(time.suffix(3)) : time.hasSuffix("00") ? ":30" : ":00"))
    }
    private func arrow(_ isHour:Bool,_ delta:Int) -> some View {
        Button { step(isHour,delta) } label:{
            Image(systemName:delta > 0 ? "chevron.up" : "chevron.down").frame(width:64,height:44)
        }.accessibilityLabel((delta > 0 ? "增加" : "减少")+(isHour ? "小时" : "分钟"))
    }
    private func digit(_ isHour:Bool) -> some View {
        VStack(spacing:0) {
            arrow(isHour,1)
            Group {
                if isHour {
                    TextField("时",text:Binding(get:{hour},set:{ input in
                        guard input.count <= 2,input.allSatisfy({ $0.isASCII && $0.isNumber }) else { return }
                        hour = input
                        if let h = Int(input),(0...23).contains(h) {
                            update(String(format:"%02d",h)+String(time.suffix(3)))
                        }
                    })).keyboardType(.numberPad).focused($typing).multilineTextAlignment(.center)
                        .onChange(of:typing) { active in
                            if !active && hour.count == 1 { hour = "0"+hour }
                        }
                } else { Text(String(time.suffix(2))) }
            }.font(.title.monospacedDigit()).frame(width:80,height:56).campusGlass(radius:14)
            arrow(isHour,-1)
        }
    }
    private var editor:some View {
        VStack(spacing:8) {
            Text(date+(error.isEmpty ? " · 共 "+slot.durationLabel : "")).font(.subheadline)
            CampusRecordTabs(folders:["开始 "+slot.start,"结束 "+slot.end],selected:Binding(get:{endpoint},set:select))
            HStack { digit(true); Text(":").font(.title); digit(false) }
            LazyVGrid(columns:[GridItem(.adaptive(minimum:74),spacing:6)],spacing:6) {
                ForEach([30,60,120,180,240],id:\.self) { length in
                    let target = slot.target(length) ?? ""
                    let allowed = !slot.expired && hours.times.contains(slot.start) && hours.ends(slot.start).contains(target) && (0...23).contains(Int(hour) ?? -1)
                    let chosen = allowed && slot.end == target
                    Button {
                        typing = false
                        preferredLength = length
                        slot.end = target
                        if endpoint == 1 { hour = String(target.prefix(2)) }
                    } label:{
                        Text(length == 30 ? "半小时" : "\(length/60)小时").font(.subheadline)
                            .frame(maxWidth:.infinity,minHeight:44)
                            .foregroundStyle(chosen ? Color.white : HUNAUColors.primary)
                            .background(chosen ? HUNAUColors.action : Color.clear,in:Capsule())
                            .campusGlass(radius:22)
                    }.buttonStyle(.plain).disabled(!allowed).opacity(allowed ? 1 : 0.38)
                }
            }
            if !error.isEmpty { Text(error).font(.caption).foregroundStyle(.red) }
        }
    }
    var body:some View {
        CampusDialogCard {
            VStack {
                Text("预约时段").font(.headline)
                ViewThatFits(in:.vertical) {
                    editor.fixedSize(horizontal:false,vertical:true)
                    ScrollView { editor }.scrollDismissesKeyboard(.interactively)
                }
                HStack {
                    Button("取消",action:cancel)
                    Spacer()
                    Button("确定") {
                        if slot.expired { expired = true } else { apply(slot) }
                    }.disabled(!error.isEmpty)
                }.frame(minHeight:44)
            }
        }.onAppear {
            preferredLength = LibrarySlot.minutes(slot.end)-LibrarySlot.minutes(slot.start)
            select(initial)
        }
    }
}
