import Foundation
import Combine

@MainActor final class LibraryModel: ObservableObject {
    let api:LibraryAPI
    @Published var tab: LibraryTab = .quick
    @Published var date = Date()
    @Published var hours = LibraryHours(day:"",times:[],advance:1,minimum:0,maximum:0,pauses:[])
    @Published var stage: LibraryStage = .home
    @Published var mode: LibraryMode = .scene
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
        if tab == .quick,stage == .result,let requested { slot = requested }
        selected = ""; focus = ""; query = ""
        stage = .home; mode = .scene; grid = nil; room = LibraryItem()
    }
    func close() {
        guard !writing else { return }
        prompt = nil
        task?.cancel()
        busy = false
        errorText = ""
        if history != nil { history = nil }
        else if stage == .result && tab == .manual {
            stage = .time; selected = ""; focus = ""; mode = .scene; query = ""
        } else {
            clearRoom()
            if tab == .manual && rooms.isEmpty { date = Date();refresh() }
        }
    }
    func cancelRead() {
        guard !writing else { return }
        task?.cancel();busy = false;errorText = ""
    }
    func changeTab(_ index:Int) {
        guard let next = LibraryTab(rawValue: index) else { return }
        guard !writing,tab != next else { return }
        task?.cancel(); busy = false; errorText = ""
        clearRoom(); history = nil; tab = next; date = Date(); refresh()
    }
    private func run<T:Sendable>(_ load:@escaping @Sendable (LibraryAPI) async throws -> T,
                                 write:Bool = false, verifySign:Bool = false, done:@escaping (T) -> Void) {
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
                if !write,tab == .quick,stage == .home,["暂无匹配座位","匹配座位已失效，请重新匹配"].contains(errorText) {
                    feedback = CampusFeedback(errorText,.failure)
                    errorText = ""
                }
                if write {
                    clearRoom()
                    // 签到超时后只查询状态，避免重复写入。
                    if verifySign && !(error is LibraryFailure) {
                        feedback = CampusFeedback(errorText,.pending)
                        refresh()
                    } else {
                        feedback = CampusFeedback(errorText,.failure)
                        if verifySign { errorText = "" }
                    }
                }
            }
        }
    }

    func refresh() {
        if history != nil { records(); return }
        if tab == .catalog { if !keyword.isEmpty { search() }; return }
        if stage == .result {
            if tab == .manual { enter() }
            else {
                // 刷新匹配结果只重新检查当前房间，不退出结果页或重新分配座位。
                let id = room["roomId"],t = slot
                run({ try await $0.grid(id,t) }) { grid in
                    self.grid = grid
                    if !grid.seats.availableMatch(self.selected) {
                        self.errorText = "匹配座位已失效，请重新匹配"
                    }
                }
            }
            return
        }
        let quick = tab == .quick
        if quick { clearRoom() }
        if stage == .home { rooms = [] }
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
            if self.stage == .time && !list.contains(where:{ $0["id"] == self.room["id"] }) {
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
            self.history = ((more ? self.history ?? [] : []) + value.0).uniqueBookings()
            self.cursor = value.1
        }
    }

    func open(_ r:LibraryItem) {
        let t = slot
        run({ try await $0.grid(r["id"],t,live:false) }) {
            self.clearRoom(); self.room = r; self.stage = .time; self.grid = $0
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
            self.grid = $0; self.stage = .result; self.mode = $0.valid ? .scene : .list
        }
    }
    private var requested:LibrarySlot?
    func match() {
        let t = stage == .result ? (requested ?? slot) : slot, scope = filter
        guard stillAvailable(t) else { return }
        requested = t
        // 重新匹配时保留当前结果页，成功后一次替换房间和座位。
        if stage != .result { clearRoom() }
        run({ api in try await LibraryRepository(api: api).match(scope, t) }) { result in
            var row = result.0
            // 部分匹配响应只有房间编号，按编号补齐位置。
            if let detail = self.rooms.first(where:{ $0["id"] == row["roomId"] }) {
                for key in LibraryAPI.levels where row[key].isEmpty { row.fields[key] = detail[key] }
            }
            self.room = row; self.slot = result.1; self.grid = result.2
            self.selected = result.0["seatNum"]; self.focus = self.selected; self.stage = .result
        }
    }
    func ask(_ row:LibraryItem,_ number:String,_ t:LibrarySlot,_ quick:Bool = false) {
        let id = row[quick ? "roomId" : "id"]
        guard !id.isEmpty,!number.isEmpty else { errorText = "座位信息不完整"; return }
        prompt = LibraryPrompt(title:"确认预约",text:"",booking:BookingSummary(number:number,place:row.place,slot:t)) { [weak self] in
            self?.submit("预约") { try await $0.reserve(id,number,t,quick) }
        }
    }
    private func submit(_ title:String,verifySign:Bool = false,_ perform:@escaping @Sendable (LibraryAPI) async throws -> Void) {
        run(perform,write:true,verifySign:verifySign) { _ in
            self.clearRoom()
            self.feedback = CampusFeedback(title+"成功")
            self.refresh()
        }
    }
    func action(_ row:LibraryItem,_ key:String,_ title:String) {
        if key == "sign" {
            guard ready, history == nil, row["status"] == "0",
                  current.contains(where: { $0["id"] == row["id"] && $0["status"] == "0" }) else { return }
            submit(title,verifySign:true) { try await $0.action(key,row) }
            return
        }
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
        let text = row.place+" · "+row["seatNum"]+" 号"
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
