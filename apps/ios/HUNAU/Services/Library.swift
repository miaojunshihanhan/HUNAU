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
    static func minutes(_ t:String) -> Int { (Int(t.prefix(2)) ?? 0)*60+(Int(t.suffix(2)) ?? 0) }
    func target(_ length:Int) -> String? {
        let total = Self.minutes(start)+length
        guard (0..<1440).contains(total) else { return nil }
        return String(format:"%02d:%02d",total/60,total%60)
    }
    var expired:Bool {
        guard let time = ISO8601DateFormatter().date(from:day+"T"+start+":00+08:00") else { return true }
        return time < Date()
    }
    var durationLabel:String {
        let length = Self.minutes(end)-Self.minutes(start)
        var parts = [String]()
        if length >= 60 { parts.append("\(length/60) 小时") }
        if length%60 != 0 { parts.append("\(length%60) 分钟") }
        return parts.joined(separator:" ")
    }
    var display:String { "\(day)  \(start)–\(end)" }
    var fields:[String:String] { ["day":day,"startTime":start,"endTime":end] }
}
nonisolated struct WallPart: Sendable {
    let x:Float, y:Float, turn:Float, width:Float
}
nonisolated struct LibraryCell: Sendable {
    let x:Int, y:Int, number:String, label:String
    var wall:WallPart? = nil
    var available:Bool { !number.isEmpty && label.isEmpty }
}
nonisolated struct LibraryGrid: Sendable {
    let cols:Int, rows:Int, cells:[LibraryCell], seats:[LibraryCell], valid:Bool
    private nonisolated struct Side {
        let x:Int, y:Int, dx:Int, dy:Int, n:Int
        let length:Float
        let samples:[[Int]]
        let doors:Set<Int>
        let solid:Bool
    }
    // 沿房间轮廓分面，同一面门窗和墙角共用方向。
    static func boundary(_ cells:[LibraryCell],_ w:Int,_ h:Int) -> [LibraryCell] {
        let seats = cells.filter { !$0.number.isEmpty }
        guard (3...500).contains(w),(3...500).contains(h),!seats.isEmpty,
              cells.allSatisfy({ (0...w).contains($0.x) && (0...h).contains($0.y) }) else { return cells }
        func key(_ x:Int,_ y:Int) -> Int { y*(w+1)+x }
        let occupied = Set(seats.map { key($0.x,$0.y) })
        var fixtures = [Int:LibraryCell]()
        for c in cells where c.number.isEmpty {
            let k = key(c.x,c.y)
            if occupied.contains(k) { continue }
            if fixtures[k] == nil || c.label.contains("门") || fixtures[k]?.label == "设施" { fixtures[k] = c }
        }
        func x(_ p:Int) -> Int { p%(w+1) }
        func y(_ p:Int) -> Int { p/(w+1) }
        func cross(_ a:Int,_ b:Int,_ c:Int) -> Int {
            let u = (x(b)-x(a))*(y(c)-y(a))
            let v = (y(b)-y(a))*(x(c)-x(a))
            return u-v
        }
        func chain(_ points:[Int]) -> [Int] {
            var out = [Int]()
            for p in points {
                while out.count >= 2 && cross(out[out.count-2],out[out.count-1],p) <= 0 {
                    out.removeLast()
                }
                out.append(p)
            }
            return Array(out.dropLast())
        }
        let points = occupied.union(fixtures.keys).sorted { (x($0),y($0)) < (x($1),y($1)) }
        var hull = chain(points)+chain(Array(points.reversed()))
        guard hull.count >= 3 else { return cells }
        // 合并栅格斜线上的阶梯，避免一段斜墙分裂成许多短墙。
        while hull.count > 3 {
            guard let cut = hull.indices.first(where:{ i in
                let a = hull[(i+hull.count-1)%hull.count], c = hull[(i+1)%hull.count]
                let distance = hypot(Double(x(c)-x(a)),Double(y(c)-y(a)))
                return Double(abs(cross(a,hull[i],c))) <= 0.8*distance
            }) else { break }
            hull.remove(at:cut)
        }
        // 沿设施追踪内凹墙，跨门洞只连接追踪路径，不填掉门格。
        let corners = Set(hull)
        func trace(_ a:Int,_ b:Int) -> [Int] {
            guard fixtures[a] != nil,fixtures[b] != nil else { return [a] }
            let n = max(abs(x(a)-x(b)),abs(y(a)-y(b)))
            var queue = [a],prev = [a:a],head = 0
            while head < queue.count && prev[b] == nil && head < 8*n {
                let p = queue[head]
                head += 1
                let before = queue.count
                for u in -1...1 {
                    for v in -1...1 {
                        let px = x(p)+u,py = y(p)+v
                        guard (0...w).contains(px),(0...h).contains(py) else { continue }
                        let q = key(px,py)
                        if prev[q] != nil || fixtures[q] == nil || (q != b && corners.contains(q)) { continue }
                        if u != 0 && v != 0 && (fixtures[key(x(p),py)] != nil || fixtures[key(px,y(p))] != nil) { continue }
                        prev[q] = p
                        queue.append(q)
                    }
                }
                // 先沿实墙转弯，走到断头才沿来向跨过门洞，防止把整段内凹墙抹平。
                guard queue.count == before,p != a,n >= 2,let previous = prev[p] else { continue }
                let u = (x(p)-x(previous)).signum(),v = (y(p)-y(previous)).signum()
                for step in 2...n {
                    let px = x(p)+u*step,py = y(p)+v*step
                    guard (0...w).contains(px),(0...h).contains(py) else { break }
                    let q = key(px,py)
                    if occupied.contains(q) || corners.contains(q) || prev[q] != nil { break }
                    if fixtures[q] == nil { continue }
                    if (0...w).contains(px+u),(0...h).contains(py+v),fixtures[key(px+u,py+v)] != nil {
                        prev[q] = p
                        queue.append(q)
                    }
                    break
                }
            }
            guard prev[b] != nil else { return [a] }
            var path = [b]
            while let last = path.last,last != a,let previous = prev[last] { path.append(previous) }
            guard path.count <= 3*n+1 else { return [a] }
            path.reverse()
            var bends = [Int]()
            func simplify(_ lo:Int,_ hi:Int) {
                let p = path[lo],q = path[hi]
                let distance = hypot(Double(x(q)-x(p)),Double(y(q)-y(p)))
                let mid = ((lo+1)..<hi).max { abs(cross(p,q,path[$0])) < abs(cross(p,q,path[$1])) }
                if let mid,Double(abs(cross(p,q,path[mid]))) > 0.9*distance {
                    simplify(lo,mid)
                    simplify(mid,hi)
                } else { bends.append(p) }
            }
            simplify(0,path.count-1)
            return bends
        }
        let contour = hull.indices.flatMap { trace(hull[$0],hull[($0+1)%hull.count]) }
        var sides = [Side]()
        for index in contour.indices {
            let a = contour[index], b = contour[(index+1)%contour.count]
            let dx = x(b)-x(a), dy = y(b)-y(a)
            let n = max(abs(dx),abs(dy))
            let length = hypot(Float(dx),Float(dy))
            var samples = [[Int]]()
            var blocked = false
            for i in 0...n {
                let u = x(a)+Int((Float(dx*i)/Float(n)).rounded(.toNearestOrAwayFromZero))
                let v = y(a)+Int((Float(dy*i)/Float(n)).rounded(.toNearestOrAwayFromZero))
                if occupied.contains(key(u,v)) { blocked = true }
                var matches = [Int]()
                for delta in -1...1 {
                    let px = abs(dx) >= abs(dy) ? u : u+delta
                    let py = abs(dx) >= abs(dy) ? v+delta : v
                    guard px >= min(x(a),x(b)),px <= max(x(a),x(b)),
                          py >= min(y(a),y(b)),py <= max(y(a),y(b)) else { continue }
                    let p = key(px,py)
                    if fixtures[p] != nil && Float(abs(cross(a,b,p))) < length*0.99 { matches.append(p) }
                }
                samples.append(matches)
            }
            let anchored = n >= 4 && [0,1,n-1,n].allSatisfy { !samples[$0].isEmpty }
            let solid = !samples[0].isEmpty && !samples[n].isEmpty && !blocked &&
                (anchored || samples.filter { !$0.isEmpty }.count*2 >= n+1)
            let doors = Set(samples.indices.filter { i in
                (solid && samples[i].isEmpty) || samples[i].contains { fixtures[$0]?.label.contains("门") == true }
            })
            sides.append(Side(x:x(a),y:y(a),dx:dx,dy:dy,n:n,length:length,samples:samples,doors:doors,solid:solid))
        }
        var result = fixtures
        var panels = [LibraryCell]()
        // 固定穿插单窗、双窗、三联窗，旋转和刷新时不重新随机布局。
        let bays = Array("窗窗墙窗墙窗窗窗墙墙窗窗墙窗窗窗墙窗墙墙窗窗墙窗墙窗窗窗墙")
        for side in sides {
            let n = side.n
            guard side.samples.filter({ !$0.isEmpty }).count >= 3 || (side.solid && n == 1) else { continue }
            let windows = side.solid && side.doors.isEmpty && sides.contains { other in
                let dot = Float(side.dx*other.dx+side.dy*other.dy)
                guard dot < -0.9*side.length*other.length else { return false }
                return other.doors.contains { j in
                    let u = Float(other.x-side.x)+Float(other.dx*j)/Float(other.n)
                    let v = Float(other.y-side.y)+Float(other.dy*j)/Float(other.n)
                    let along = u*Float(side.dx)+v*Float(side.dy)
                    return along >= 0 && along <= side.length*side.length
                }
            }
            let turn = atan2(-Float(side.dy),Float(side.dx))
            var paired = -1
            for i in 0...n {
                if i == paired { continue }
                if side.samples[i].isEmpty && !side.doors.contains(i) { continue }
                // 两格共用一副双开门框，奇数余格为单门，不跨转角合并。
                let double = i > 0 && i+1 < n && side.doors.contains(i) && side.doors.contains(i+1)
                let last = double ? i+1 : i
                if double { paired = last }
                for j in i...last {
                    for p in side.samples[j] { result.removeValue(forKey:p) }
                }
                let from = i == 0 && side.solid ? 0 : Float(i)-0.5
                let to = last == n && side.solid ? Float(n) : Float(last)+0.5
                let t = (from+to)/Float(2*n)
                let part = WallPart(x:Float(side.x)+Float(side.dx)*t,y:Float(side.y)+Float(side.dy)*t,
                                    turn:turn,width:side.length*(to-from)/Float(n))
                let window = windows && i > 0 && i < n && bays[(i-1)%bays.count] == "窗"
                let name = double ? "双开门" : side.doors.contains(i) ? "门" : window ? "窗" : "墙"
                let px = side.x+Int((Float(side.dx*i)/Float(n)).rounded())
                let py = side.y+Int((Float(side.dy*i)/Float(n)).rounded())
                panels.append(LibraryCell(x:px,y:py,number:"",label:name,wall:part))
            }
        }
        return Array(result.values)+panels+seats
    }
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
        items = Self.boundary(items,w,h)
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

nonisolated struct BookDetail:Sendable {
    typealias Field = (String,String)
    var fields = [Field]()
    var copies = [[Field]]()

    init(_ html:String) throws {
        let doc = try SwiftSoup.parse(html)
        for p in try doc.select(".catalog p") {
            let raw = try p.text().trimmingCharacters(in:.whitespacesAndNewlines)
            if raw.isEmpty { continue }
            if let split = raw.firstIndex(where:{ $0 == "：" || $0 == ":" }),
               (1...16).contains(raw[..<split].count),raw.index(after:split) < raw.endIndex {
                fields.append((String(raw[..<split]),String(raw[raw.index(after:split)...]).trimmingCharacters(in:.whitespaces)))
            } else { fields.append(("",raw)) }
        }
        let keys = ["馆藏地","条码号","索书号","状态","馆藏状态","馆藏位置"]
        for table in try doc.select(".tableLib .tableCon table") {
            var headers = [String]()
            for row in try table.select("tr") {
                let columns = try row.select("th,td").map { try $0.text() }
                let heading = try row.select("td").isEmpty()
                if !columns.isEmpty && (heading || (headers.isEmpty && columns.filter { keys.contains($0) }.count >= 2)) {
                    headers = columns
                    continue
                }
                // 表头错位或合并单元格时保留整行原文。
                if !headers.isEmpty && columns.count == headers.count {
                    let values = zip(headers,columns).filter { !$0.1.isEmpty }
                    if !values.isEmpty { copies.append(values) }
                } else {
                    let raw = try row.text()
                    if !raw.isEmpty { copies.append([("",raw)]) }
                }
            }
        }
        if fields.isEmpty && copies.isEmpty { throw LibraryFailure("无法读取馆藏详情") }
    }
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
            .filter { $0 % 30 == 0 }.map { date.addingTimeInterval(Double($0)*60) }.filter { $0 >= Date() }.map { Self.format($0,"HH:mm") }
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
                book.info = "作者："+author
                if book["publisher"].contains("出版社") { book.info += "\n出版："+book["publisher"] }
                book.info += "\n索书号："+call
                if let isbn = words.first(where:{ !$0.replacingOccurrences(of:"-",with:"").captures("^(?:\\d{9}|\\d{12})[0-9Xx]$").isEmpty }) {
                    book.info += "\nISBN："+isbn
                }
            }
            books.append(book)
        }
        guard !books.isEmpty || total == 0 || text.contains("没有找到") else { throw LibraryFailure("无法识别馆藏结果") }
        return (books,total ?? books.count)
    }
    func detail(_ book:LibraryItem) async throws -> BookDetail {
        var fields = book.fields.merging(school) { _,b in b }
        fields["language"] = ""
        let html = try await fetch(opac+"/search/bookDetail",form:fields,ref:opac+"/")
        return try BookDetail(html)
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
