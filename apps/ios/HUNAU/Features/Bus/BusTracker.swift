import Combine
import SwiftUI
import CoreLocation

// 校园局部平面坐标（米），以 GCJ-02 校园中心为原点。
struct BusPoint {
    let x, y: Double
    init(_ x: Double, _ y: Double) { self.x = x; self.y = y }
    init(lat: Double, lng: Double) { self.init((lng-113.08241)*98000, (lat-28.181255)*111195) }
    func distance(_ p: BusPoint) -> Double { hypot(x-p.x, y-p.y) }
}

let busLoop = [
    BusPoint(-232.75,224.61),
    BusPoint(-199.43,258.31),
    BusPoint(-101.43,323.24),
    BusPoint(-49.49,338.26),
    BusPoint(46.06,357.49),
    BusPoint(158.76,363.05),
    BusPoint(241.08,365.28),
    BusPoint(245.49,291.89),
    BusPoint(247.74,245.18),
    BusPoint(253.33,77.06),
    BusPoint(258.23,-79.50),
    BusPoint(265.58,-173.13),
    BusPoint(347.61,-171.24),
    BusPoint(347.41,-263.53),
    BusPoint(354.76,-365.28),
    BusPoint(138.18,-364.16),
    BusPoint(-31.36,-363.05),
    BusPoint(-248.92,-360.83),
    BusPoint(-302.33,-280.77),
    BusPoint(-325.36,-232.95),
    BusPoint(-337.12,-199.60),
    BusPoint(-350.84,-120.65),
    BusPoint(-354.76,-58.38),
    BusPoint(-348.39,3.89),
    BusPoint(-332.22,55.04),
    BusPoint(-323.40,86.18),
    BusPoint(-295.96,144.00),
    BusPoint(-257.25,199.60)
]
let busStops = [0:"红旗市场",2:"丰泽公寓",4:"丰泽公寓南门",5:"修业广场",6:"金岸公寓",9:"图书馆",
                10:"东田径场",11:"芷兰二食堂",15:"二教南",16:"七教南",17:"西南角",21:"十三教"]
private let distances: [Double] = {
    var result = [0.0]
    for i in busLoop.indices {
        result.append(result[i] + busLoop[i].distance(busLoop[(i+1) % busLoop.count]))
    }
    return result
}()
let loopLength = distances[busLoop.count]
private func ahead(_ d: Double) -> Double {
    let r = d.truncatingRemainder(dividingBy: loopLength)
    return r < 0 ? r + loopLength : r
}

func alongLoop(_ meters: Double) -> BusPoint {
    let d = ahead(meters)
    let i = (distances.firstIndex { $0 > d } ?? 1) - 1
    let a = busLoop[i], b = busLoop[(i+1) % busLoop.count]
    let t = (d-distances[i])/(distances[i+1]-distances[i])
    return BusPoint(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
}

// 绘制和点击使用同一条里程曲线。预测仍用最新定位，不能跟着动画滞后。
struct BusMotion {
    let start, delta, duration: Double
    let time: Date
    private let acceleration = 2.0
    private let axis, u, peak, ramp, endRamp, cruise: Double

    private let catchingUp: Bool
    private let initial: Double

    init(start: Double, delta: Double = 0, time: Date = .distantPast, initial: Double = 0, catchingUp: Bool = false) {
        self.initial = initial
        self.catchingUp = catchingUp
        self.start = start
        self.delta = delta
        self.time = time
        axis = delta < initial*abs(initial)/(2*acceleration) ? -1 : 1
        u = axis*initial
        peak = min(7.5,sqrt(max(0,acceleration*axis*delta+u*u/2)))
        ramp = (peak-u)/acceleration
        endRamp = (peak*peak-u*u)/(2*acceleration)
        cruise = peak == 0 ? 0 : max(0,(axis*delta-endRamp-peak*peak/(2*acceleration))/peak)
        duration = catchingUp ? min(2,max(0.4,abs(delta)/20)) : ramp+cruise+peak/acceleration
    }
    func active(_ now: Date) -> Bool { duration > 0 && now.timeIntervalSince(time) < duration }
    func velocity(_ now: Date) -> Double {
        let t = max(0,now.timeIntervalSince(time))
        if catchingUp {
            let s = min(1,t/duration)
            return (1-s)*(6*s*delta/duration+initial*(1-3*s))
        }
        return axis*min(u+acceleration*t,peak,acceleration*max(0,duration-t))
    }
    func at(_ now: Date) -> Double {
        let t = max(0,now.timeIntervalSince(time))
        let left = duration-t
        if left <= 0 { return ahead(start+delta) }
        // 三次 Hermite 曲线继承换目标瞬间的速度，到达时速度为零。
        if catchingUp {
            let s = t/duration
            return ahead(start+delta*s*s*(3-2*s)+initial*t*(1-s)*(1-s))
        }
        if t < ramp { return ahead(start+axis*t*(u+acceleration*t/2)) }
        if t < ramp+cruise { return ahead(start+axis*(endRamp+peak*(t-ramp))) }
        return ahead(start+delta-axis*acceleration*left*left/2)
    }
    func to(_ target: Double, _ now: Date, recovering: Bool = false) -> BusMotion {
        let current = at(now), speed = velocity(now)
        let gap = ahead(target-current+loopLength/2)-loopLength/2
        // 追赶途中即使新目标很近，也不能突然切回常规限速。
        if recovering || abs(gap) > 60 || (catchingUp && active(now)) {
            if gap == 0 && speed == 0 { return BusMotion(start: current) }
            return BusMotion(start: current,delta: gap,time: now,initial: speed,catchingUp: true)
        }
        if abs(gap) < 1.5 && speed == 0 { return BusMotion(start: current) }
        return BusMotion(start: current,delta: gap,time: now,initial: speed)
    }
}

func busAngle(_ pos: Double, _ direction: Int) -> Double {
    let d = direction < 0 ? -6.0 : 6.0
    let a = alongLoop(pos-d), b = alongLoop(pos+d)
    return atan2(a.y-b.y,b.x-a.x)
}

struct Shuttle {
    let id: Int
    let point: BusPoint
    let pos: Double
    let direction: Int
    let moved: Date
    var motion: BusMotion
    var parked = false
    var reverseMeters = 0.0
    var waiting = false
    var syncOnFix = false
    var expiresAt: Date { moved.addingTimeInterval(60) }
    // 逐车保留校准标记，直到回前台后收到有效定位。
    func suspendTracking(_ now: Date) -> Shuttle {
        var frozen = hold(now)
        frozen.syncOnFix = true
        return frozen
    }
    // 漏报时冻结画面，不为旧定位续期。
    func hold(_ now: Date) -> Shuttle {
        if waiting { return self }
        var frozen = self
        frozen.waiting = true
        frozen.motion = BusMotion(start: motion.at(now))
        frozen.reverseMeters = 0
        return frozen
    }
    var nearby: String {
        let p = alongLoop(waiting ? motion.start : pos)
        let index = busStops.keys.min { p.distance(busLoop[$0]) < p.distance(busLoop[$1]) }
        return index.flatMap { busStops[$0] } ?? ""
    }
    var nextStop: Int? { waiting || direction == 0 ? nil : busStops.keys.min { remaining($0) < remaining($1) } }
    var directionText: String { direction == 0 ? "方向待定" : (direction == 1 ? "顺时针" : "逆时针") }
    func remaining(_ stop: Int) -> Double { ahead((distances[stop]-pos)*Double(direction)) }
    func eta(_ stop: Int) -> Int {
        let meters = remaining(stop)
        let via = busStops.keys.filter { remaining($0) > 0 && remaining($0) < meters }.count
        return Int(ceil(meters/250 + Double(via)*0.25))
    }

    static func project(_ id: Int, _ p: BusPoint, _ heading: Double, _ speed: Double, _ previous: Shuttle?, now: Date = Date()) -> Shuttle? {
        var best = 65.0
        var match: Shuttle?
        for i in busLoop.indices {
            let a = busLoop[i], b = busLoop[(i+1) % busLoop.count]
            let dx = b.x-a.x, dy = b.y-a.y
            let size = hypot(dx,dy)
            let t = min(1,max(0,((p.x-a.x)*dx+(p.y-a.y)*dy)/(size*size)))
            let gap = p.distance(BusPoint(a.x+t*dx,a.y+t*dy))
            guard gap < best else { continue }
            best = gap
            let pos = distances[i]+size*t
            // 跨环线起点时按最短有向距离判定方向。
            let delta = previous.map { ahead(pos-$0.pos+loopLength/2)-loopLength/2 } ?? 0
            let angle = heading * .pi / 180
            let dot = (sin(angle)*dx+cos(angle)*dy)/size
            // 航向只用于首次定向，已定向时用沿线位移排除低速和弯道的航向噪声。
            var direction = previous?.direction ?? 0
            if direction == 0 {
                if (10...110).contains(abs(delta)) { direction = delta > 0 ? 1 : -1 }
                // 顺时针车辆更多，仅靠首帧航向判定逆时针时要求更高的吻合度。
                else if speed >= 4 && (0...360).contains(heading) && (dot > 0.65 || dot < -0.85) { direction = dot > 0 ? 1 : -1 }
            } else if let prev = previous, !prev.syncOnFix, now.timeIntervalSince(prev.moved) <= 15,
                      delta * Double(direction) < 0, abs(delta) <= 110 {
                // 暂存反向偏移，避免地图倒退或到站预测跳到下一圈。至少两次有效移动且累计 24 米才掉头。
                let back = abs(delta), prior = prev.reverseMeters
                if prior >= 4 && back >= 24 && back >= prior+4 {
                    direction = -direction
                } else {
                    let evidence = back < 4 || back < prior-4 ? 0 : (prior == 0 ? back : prior)
                    match = Shuttle(id: id,point: prev.point,pos: prev.pos,direction: direction,moved: now,
                                    motion: prev.motion,reverseMeters: evidence,waiting: prev.waiting)
                    continue
                }
            }
            var motion = BusMotion(start: pos)
            if let prev = previous {
                let recovering = prev.waiting || prev.syncOnFix
                motion = prev.pos == pos && !prev.parked && !recovering
                    ? prev.motion : prev.motion.to(pos,now,recovering: recovering)
            }
            match = Shuttle(id: id, point: p, pos: pos, direction: direction, moved: now, motion: motion)
        }
        return match
    }

    static func decode(_ data: Data, old: [Shuttle], now: Date = Date()) throws -> [Shuttle] {
        guard let root = try JSONSerialization.jsonObject(with: data) as? CampusJSON,
              let payload = root["data"] as? CampusJSON,
              let gps = payload["gps_data"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        let offline = (payload["offline_buses"] as? [Any] ?? []).compactMap { item -> Int? in
            if let row = item as? CampusJSON { return Int(row.field("bus_id","id")) }
            return Int(String(describing: item))
        }
        var seen = Set<Int>()
        let retained = old.filter { $0.expiresAt > now }
        let fresh = gps.compactMap { r -> Shuttle? in
            guard let id = Int(r.field("bus_id")), id >= 0, !offline.contains(id),
                  !["1","true"].contains(r.field("stale")), let age = Double(r.field("age")), age < 30 else { return nil }
            let prev = retained.first { $0.id == id }
            // 停车包可缺坐标，沿用最近一分钟内的有效行车位置，不续期。
            if r.field("status") == "2", var stopped = prev {
                stopped.waiting = false
                stopped.parked = true
                stopped.reverseMeters = 0
                stopped.motion = BusMotion(start: stopped.motion.at(now))
                return stopped
            }
            guard r.field("status") == "1", let lat = Double(r.field("lat")), lat.isFinite,
                  let lng = Double(r.field("lng")), lng.isFinite else { return nil }
            return project(id, BusPoint(lat: lat,lng: lng), Double(r.field("direct")) ?? .nan, Double(r.field("speed")) ?? 0, prev, now: now)
        }.filter { seen.insert($0.id).inserted }
        return fresh + retained.filter { !seen.contains($0.id) }.map { $0.hold(now) }
    }
}

// 示意图等距排站，先换算为从丰泽公寓出发的里程，再按真实站距插值。
struct BusRail {
    private let origin: Double
    private let direction: Double
    private let marks: [Double]
    init(_ order: [Int],_ direction: Int) {
        let start = distances[order[0]]
        self.origin = start
        self.direction = Double(direction)
        self.marks = order.map { ahead((distances[$0]-start)*Double(direction)) } + [loopLength]
    }
    func index(at position: Double) -> Double {
        let d = ahead((position-origin)*direction)
        let end = max(1,marks.firstIndex { $0 >= d } ?? (marks.count-1))
        let start = end-1
        // 站点周围 6 米内对齐站点，减少停车时的轻微漂移。
        if d-marks[start] <= 6 { return Double(start) }
        if marks[end]-d <= 6 { return Double(end) }
        return Double(start)+(d-marks[start])/(marks[end]-marks[start])
    }
}
