import Foundation
import SwiftSoup
import CryptoKit

nonisolated struct LibraryItem: Sendable, Equatable {
    var fields: [String:String] = [:]
    var title = ""
    var info = ""

    subscript(_ key:String) -> String { fields[key] ?? "" }
    var place:String { LibraryAPI.levels.map { self[$0] }.filter { !$0.isEmpty }.joined(separator:" · ") }
    init(_ row:CampusJSON = [:]) {
        for key in row.keys { fields[key] = row.field(key) }
    }
}
nonisolated struct LibrarySlot: Sendable {
    var day:String
    var start:String
    var end:String
    var durationLabel:String {
        func minutes(_ t:String) -> Int { (Int(t.prefix(2)) ?? 0)*60+(Int(t.suffix(2)) ?? 0) }
        let length = minutes(end)-minutes(start)
        var parts = [String]()
        if length >= 60 { parts.append("\(length/60) 小时") }
        if length%60 != 0 { parts.append("\(length%60) 分钟") }
        return parts.joined(separator:" ")
    }
    var display:String { "\(day)  \(start)–\(end)" }
    var fields:[String:String] { ["day":day,"startTime":start,"endTime":end] }
}
nonisolated struct LibraryCell: Sendable {
    let x:Int, y:Int, number:String, label:String
    var available:Bool { !number.isEmpty && label.isEmpty }
}
nonisolated struct LibraryGrid: Sendable {
    let cols:Int, rows:Int, cells:[LibraryCell], seats:[LibraryCell], valid:Bool
    init(_ data:CampusJSON, used:Set<String>) {
        let meta = data["otherDatas"] as? CampusJSON ?? [:]
        let w = Int(meta.field("x")) ?? 0
        let h = Int(meta.field("y")) ?? 0
        cols = w
        rows = h
        var items = [LibraryCell]()
        let config = try? JSONSerialization.jsonObject(with:Data(meta.field("config").utf8))
        let aliases = ["wall":"墙","door":"门","entrance":"门","exit":"门","window":"窗","pillar":"柱","column":"柱"]
        for row in (meta["config"] as? [CampusJSON] ?? config as? [CampusJSON] ?? []) {
            guard let x = Int(row.field("x")),let y = Int(row.field("y")),x >= 0,y >= 0,x <= w,y <= h else { continue }
            let name = ["label","name","typeName","type"].map { row.field($0) }.first { !$0.isEmpty && Int($0) == nil } ?? "设施"
            items.append(LibraryCell(x:x,y:y,number:"",label:aliases[name.lowercased()] ?? name))
        }
        var numbers = [LibraryCell]()
        for row in data["seatDatas"] as? [CampusJSON] ?? [] {
            let n = row.field("seatNum")
            guard !n.isEmpty else { continue }
            let disabled = (Int(row.field("reserveStatus")) ?? 0) != 0
            let occupied = used.contains(LibraryAPI.normal(n))
            numbers.append(LibraryCell(x:Int(row.field("x")) ?? -1,y:Int(row.field("y")) ?? -1,
                                       number:n,label:disabled ? "不可用" : occupied ? "已占用" : ""))
        }
        seats = numbers
        items += numbers
        cells = items.sorted { ($0.y,$0.x) < ($1.y,$1.x) }
        valid = !numbers.isEmpty && (1...500).contains(w) && (1...500).contains(h)
            && items.allSatisfy { (0...w).contains($0.x) && (0...h).contains($0.y) }
            && Set(numbers.map { $0.y*(w+1)+$0.x }).count == numbers.count
    }
}

nonisolated struct LibraryFailure: LocalizedError {
    let errorDescription:String?
    init(_ reason:String) { errorDescription = reason }
}

nonisolated struct LibraryAPI: Sendable {
    let client: ServiceClient
    init(client:ServiceClient) { self.client = client }
    static let levels = ["firstLevelName","secondLevelName","thirdLevelName"]
    static let zone = TimeZone(identifier:"Asia/Shanghai")!
    static func format(_ date:Date, _ format:String = "yyyy-MM-dd") -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier:"en_US_POSIX")
        f.timeZone = zone
        f.dateFormat = format
        return f.string(from:date)
    }
    static func clock(_ raw:String) -> String {
        guard let ms = Double(raw) else { return String(raw.prefix(5)) }
        return format(Date(timeIntervalSince1970:ms/1000),"HH:mm")
    }
    static func normal(_ n:String) -> String { String(n.drop(while: { $0 == "0" })) }
    private let host = "https://office.chaoxing.com"
    private let fid = "4dc85b11270eab26"
    private var front:String { host+"/front/third/apps/seat/" }
    private var home:String { front+"index?fidEnc="+fid }
    private var live:String { front+"live/select?deptIdEnc="+fid }
    private let opac = "https://superlib.hunau.edu.cn"
    private let school = ["xc":"3","schoolid":"193"]
    private func encode(_ fields:[String:String]) -> String {
        fields.map { "\($0.key)=\($0.value.queryValue)" }.joined(separator:"&")
    }
    private func fetch(_ url:String, form:[String:String]? = nil, ref:String? = nil, write:Bool = false) async throws -> String {
        guard var target = URL(string:url) else { throw CampusError.invalidURL }
        for i in 0..<8 {
            var headers = ["Referer":ref ?? home]
            if target.path.hasPrefix("/data/") {
                headers["X-Requested-With"] = "XMLHttpRequest"
                headers["Origin"] = host
            }
            let page = try await client.request(target,hosts:["office.chaoxing.com","superlib.hunau.edu.cn"],
                                                headers:headers,form:i == 0 ? form.map(encode) : nil,redirects:!write)
            if let next = try page.redirect() { target = next; continue }
            let text = page.text().trimmingCharacters(in:.whitespacesAndNewlines)
            if target.path.contains("showLogin") || text.contains("[501001]") ||
                (text.hasPrefix("<") && text.contains("passport2.chaoxing.com")) { throw CampusError.sessionExpired }
            return text
        }
        throw CampusError.redirectLimit
    }
    private func seat(_ path:String, _ form:[String:String]? = nil, ref:String? = nil, write:Bool = false) async throws -> CampusJSON {
        let raw = try await fetch(host+"/data/apps/seat/"+path,form:form,ref:ref,write:write)
        guard !raw.hasPrefix("<") else { throw CampusError.sessionExpired }
        let obj = try raw.object()
        guard obj["success"] as? Bool == true else {
            let message = obj.field("msg","message")
            throw LibraryFailure(message.isEmpty ? "图书馆服务未确认操作" : message)
        }
        return obj["data"] as? CampusJSON ?? [:]
    }
    func index(_ requested:String,quick:Bool) async throws -> ([LibraryItem],[LibraryItem],LibraryHours) {
        _ = try await fetch(home)
        let data = try await seat("index?fidEnc=\(fid)&r=\(Int(Date().timeIntervalSince1970*1000))")
        var realtime = CampusJSON()
        if quick { realtime = try await seat("getstartendtime",["deptIdEnc":fid],ref:live) }
        let day = realtime.field("ymd","day").or(requested)
        let rooms = try await seat("room/list?time=&cpage=1&pageSize=100&firstLevelName=&secondLevelName=&thirdLevelName=&day=\(day)&deptIdEnc=\(fid)",ref:front+"list?deptIdEnc="+fid)
        let config = data["seatConfig"] as? CampusJSON ?? [:]
        let hours = config["commonTimeConfig"] as? CampusJSON ?? [:]
        var calendar = Calendar(identifier:.gregorian)
        calendar.timeZone = Self.zone
        let f = ISO8601DateFormatter()
        let date = f.date(from:day+"T00:00:00+08:00") ?? Date()
        let key = ["sun","mon","tues","wed","thur","fri","sat"][calendar.component(.weekday,from:date)-1]
        func minutes(_ key:String, _ fallback:Int) -> Int {
            let raw = realtime.field(key.hasSuffix("StartTime") ? "startTime" : "endTime")
            let t = Self.clock(quick ? raw : hours.field(key)).split(separator:":").compactMap { Int($0) }
            guard t.count == 2,(0..<24).contains(t[0]),(0..<60).contains(t[1]) else { return fallback }
            return t[0]*60+t[1]
        }
        let step = max(1,Int(config.field("timeUnit")) ?? 30)
        let times = stride(from:minutes(key+"StartTime",1440),through:min(1439,minutes(key+"EndTime",-1)),by:step)
            .map { date.addingTimeInterval(Double($0)*60) }.filter { $0 >= Date() }.map { Self.format($0,"HH:mm") }
        let groups = [config["commonPauseTimes"],hours[key+"PauseTimes"],realtime["commonPauseTimes"]]
        let pauses = groups.flatMap { $0 as? [CampusJSON] ?? [] }.map {
            (Self.clock($0.field("startTime")),Self.clock($0.field("endTime")))
        }
        let schedule = LibraryHours(day:day,times:times,advance:Int(config.field("reserveBeforeDay")) ?? 1,
            minimum:Double(config.field("minReserveDuration")) ?? 0,maximum:Double(config.field("reserveDuration")) ?? 0,pauses:pauses)
        return ((data["curReserves"] as? [CampusJSON] ?? []).map(LibraryItem.init),
                (rooms["seatRoomList"] as? [CampusJSON] ?? []).map(LibraryItem.init),schedule)
    }
    func history(_ cursor:String) async throws -> ([LibraryItem],String) {
        let data = try await seat("reservelist?indexId=\(cursor)&pageSize=20&type=-1&fidEnc=\(fid)&showQrCode=0")
        let rows = (data["reserveList"] as? [CampusJSON] ?? []).map(LibraryItem.init)
        let next = rows.last?["id"] ?? ""
        return (rows,data["exitNextPage"] as? Bool == true && next != cursor ? next : "")
    }
    private func select(_ id:String,_ t:LibrarySlot) -> String {
        front+"select?deptIdEnc=\(fid)&id=\(id)&day=\(t.day)&backLevel=2&fidEnc=\(fid)"
    }
    private func used(_ id:String,_ t:LibrarySlot) async throws -> Set<String> {
        let window = try await seat("room/reserve-window/check?roomId=\(id)&day=\(t.day)&deptIdEnc=\(fid)&fidEnc=\(fid)")
        if ["open","isOpen","canReserve","allowed"].contains(where:{ window.flag($0) == false }) {
            throw LibraryFailure("当前未开放预约")
        }
        var fields = t.fields
        fields["roomId"] = id
        fields["fidEnc"] = fid
        let data = try await seat("getusedseatnums",fields,ref:select(id,t))
        guard let values = data["seatReserves"] as? [Any] else { throw CampusError.invalidResponse }
        return Set(values.map { Self.normal(($0 as? CampusJSON)?.field("seatNum") ?? String(describing:$0)) })
    }
    // 缓存以当前服务实例为界，实时占用单独读取。
    let layouts = LibraryLayoutStore()
    func grid(_ id:String,_ t:LibrarySlot,live:Bool = true) async throws -> LibraryGrid {
        var usedNumbers = Set<String>()
        if live { usedNumbers = try await used(id,t) }
        let bytes:Data
        if let cached = await layouts.get(id) { bytes = cached }
        else {
            let data = try await seat("seatgrid/roomid?roomId=\(id)&fidEnc=\(fid)",ref:select(id,t))
            bytes = try JSONSerialization.data(withJSONObject:data)
            if let rows = data["seatDatas"] as? [CampusJSON], !rows.isEmpty { await layouts.put(id,bytes) }
        }
        let object = try JSONSerialization.jsonObject(with:bytes) as? CampusJSON ?? [:]
        return LibraryGrid(object,used:usedNumbers)
    }
    func match(_ filter:[String:String],_ t:LibrarySlot) async throws -> LibraryItem {
        let data = try await seat("getstartendtime",["deptIdEnc":fid],ref:live)
        guard data.field("ymd","day") == t.day,t.start >= Self.clock(data.field("startTime")),
              t.end <= Self.clock(data.field("endTime")) else { throw LibraryFailure("请选择今天开放时段内的时间") }
        var fields = filter
        fields["deptIdEnc"] = fid
        fields["startTime"] = t.start
        fields["endTime"] = t.end
        let result = try await seat("getseatinfo",fields,ref:live)
        guard let row = result["matchReserve"] as? CampusJSON else { throw LibraryFailure("暂无匹配座位") }
        return LibraryItem(row)
    }
    func reserve(_ id:String,_ n:String,_ t:LibrarySlot,_ quick:Bool) async throws {
        let taken = try await used(id,t)
        guard !n.isEmpty,!taken.contains(Self.normal(n)) else { throw LibraryFailure("座位已占用，请刷新") }
        let ref = quick ? live : select(id,t)
        let page = try await fetch(ref)
        let token = try SwiftSoup.parse(page).select("input#submit_enc").attr("value")
        guard !token.isEmpty else { throw LibraryFailure("预约页面已失效，请刷新") }
        var fields = t.fields
        fields["roomId"] = id
        fields["seatNum"] = n
        fields["captcha"] = ""
        fields["wyToken"] = ""
        if !quick { fields["deptIdEnc"] = fid }
        // 只使用本次预约页面返回的凭据，按超星表单顺序计算校验值。
        let raw = fields.keys.sorted().map { "[\($0)=\(fields[$0] ?? "")]" }.joined()+"[\(token)]"
        fields["enc"] = Insecure.MD5.hash(data:Data(raw.utf8)).map { String(format:"%02x",$0) }.joined()
        _ = try await seat("submit",fields,ref:ref,write:true)
    }
    func action(_ path:String,_ row:LibraryItem) async throws {
        guard let id = Int(row["id"]),let room = Int(row["roomId"]) else { throw CampusError.invalidResponse }
        var ref = home
        if path == "sign",let num = Int(row["seatNum"]) {
            let padded = String(format:"%03d",num)
            ref = host+"/front/apps/seat/code?id=\(room)&seatNum=\(num)&num=\(padded)&reserveId=\(id)&room=\(room)&signType=1"
        }
        _ = try await seat("\(path)?id=\(id)",ref:ref,write:true)
    }
    func search(_ key:String,_ type:String,_ page:Int) async throws -> ([LibraryItem],Int) {
        let url = opac+"/search/searchList?kw=\(key.queryValue)&schoolid=193&xc=3&searchtype=\(type)&pageIndex=\(page)&doctype=&pagingParam=%7B%7D"
        let html = try await fetch(url,ref:opac+"/")
        return try Self.catalog(html)
    }
    static func catalog(_ html:String) throws -> ([LibraryItem],Int) {
        let doc = try SwiftSoup.parse(html)
        let text = try doc.text()
        let total = text.captures("共\\s*(\\d+)\\s*条").first.flatMap { Int($0[1]) }
        var books = [LibraryItem]()
        for el in try doc.select(".list ul li") {
            var book = LibraryItem()
            for k in ["detailParam","mainKey","title","author","publisher"] {
                book.fields[k] = try el.select("input[name=\(k)]").attr("value")
            }
            book.title = book["title"]
            if book.title.isEmpty { book.title = try el.select(".title").text() }
            book.fields["title"] = book.title
            // 综合信息可纠正部分书目的错位字段，提交详情时仍使用原始表单。
            let lines = try el.select(".detail p").map { try $0.text() }
            let words = (lines.first { $0.hasPrefix("信息：") } ?? "").dropFirst(3).split(whereSeparator:\.isWhitespace).map(String.init)
            let brief = lines.filter { !$0.hasPrefix("信息：") }
            book.info = (brief.isEmpty ? lines : brief).joined(separator:"\n")
            if let author = words.first(where:{ $0.hasSuffix("著") || $0.hasSuffix("编") || $0.hasSuffix("译") }),
               let call = words.first(where:{ !$0.captures("^[A-Za-z][^/]*/\\S+$").isEmpty }) {
                book.info = "作者："+author+"\n索书号："+call
                if let isbn = words.first(where:{ !$0.replacingOccurrences(of:"-",with:"").captures("^(?:\\d{9}|\\d{12})[0-9Xx]$").isEmpty }) {
                    book.info += "\nISBN："+isbn
                }
            }
            books.append(book)
        }
        guard !books.isEmpty || total == 0 || text.contains("没有找到") else { throw LibraryFailure("无法识别馆藏结果") }
        return (books,total ?? books.count)
    }
    func detail(_ book:LibraryItem) async throws -> String {
        var fields = book.fields.merging(school) { _,b in b }
        fields["language"] = ""
        let html = try await fetch(opac+"/search/bookDetail",form:fields,ref:opac+"/")
        let doc = try SwiftSoup.parse(html)
        let body = try doc.select(".catalog p, .tableLib .tableCon table tr").map { try $0.text() }.joined(separator:"\n")
        guard !body.isEmpty else { throw LibraryFailure("无法读取馆藏详情") }
        return body
    }
}
actor LibraryLayoutStore {
    private var cache = [String:Data]()
    func get(_ key:String) -> Data? { cache[key] }
    func put(_ key:String,_ data:Data) { cache[key] = data }
}

nonisolated struct LibraryHours: Sendable {
    let day:String
    let times:[String]
    let advance:Int
    let minimum:Double
    let maximum:Double
    let pauses:[(String,String)]
    func ends(_ start:String) -> [String] {
        guard !start.isEmpty else { return [] }
        func minutes(_ t:String) -> Int { (Int(t.prefix(2)) ?? 0)*60+(Int(t.suffix(2)) ?? 0) }
        return times.filter { end in
            let length = Double(minutes(end)-minutes(start))/60
            return end > start && length >= minimum && (maximum <= 0 || length <= maximum)
                && !pauses.contains { !$0.0.isEmpty && $0.0 < end && $0.1 > start }
        }
    }
    var starts:[String] { times.filter { !ends($0).isEmpty } }
}
nonisolated func floorNumber(_ name:String) -> Int {
    guard let range = name.range(of:"-?[0-9]+|[一二三四五六七八九十两]+",options:.regularExpression) else { return Int.max }
    let token = String(name[range]).replacingOccurrences(of:"两",with:"二")
    let parts = token.components(separatedBy:"十")
    let n = Int(token) ?? (parts.count == 2 ? (parts[0].first?.wholeNumberValue ?? 1)*10 + (parts[1].first?.wholeNumberValue ?? 0) : token.first?.wholeNumberValue ?? 0)
    return name.uppercased().hasPrefix("B") || name.contains("地下") || name.contains("负") ? -n : n
}
nonisolated func preferredFloor(_ floors:[String]) -> String {
    floors.first { floorNumber($0) == 2 } ?? floors.min { floorNumber($0) < floorNumber($1) } ?? ""
}
