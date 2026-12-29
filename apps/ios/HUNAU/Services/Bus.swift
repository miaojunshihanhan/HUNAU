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

@MainActor private final class BusLocation: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    @Published var nearest: Int?
    @Published var point: BusPoint?
    private var active = false
    func start() {
        active = true
        manager.delegate = self
        manager.distanceFilter = 4
        locate()
    }
    func stop() { active = false; manager.stopUpdatingLocation(); point = nil; nearest = nil }
    private func locate() {
        guard active else { return }
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse: manager.startUpdatingLocation()
        default: nearest = nil; point = nil
        }
    }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { locate() }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) { nearest = nil; point = nil }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard active, let location = locations.last, location.horizontalAccuracy >= 0,
              abs(location.timestamp.timeIntervalSinceNow) < 60 else { return }
        let fix = location.coordinate
        // 仅在校内使用中心点的 WGS84 至 GCJ-02 偏移。
        let p = BusPoint(lat: fix.latitude-0.003170,lng: fix.longitude+0.005868)
        guard p.distance(busLoop[9]) < 3000 else { nearest = nil; point = nil; return }
        point = p
        nearest = busStops.keys.min { p.distance(busLoop[$0]) < p.distance(busLoop[$1]) }
    }
}

struct BusView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.isPushedService) private var pushed
    @Environment(\.scenePhase) private var phase
    @StateObject private var location = BusLocation()
    @State private var selected: Int?
    @State private var line = 0
    @State private var fleet: [Shuttle]?
    @State private var failed = false
    private var direction: Int { line == 0 ? 1 : -1 }
    private var stop: Int { selected ?? location.nearest ?? 9 }
    private var order: [Int] {
        let keys = busStops.keys.sorted()
        // 环线起终点共用一个丰泽公寓站。
        let start = keys.firstIndex(of: 2) ?? 0
        return keys.indices.map { keys[(start + direction * $0 + keys.count) % keys.count] }
    }

    @State private var camera = BusCamera()
    @State private var selection: [Int] = []
    @State private var fetching = false
    @State private var refresh = 0
    @State private var refreshing = false
    @State private var terminal = false
    private let green = Color(red: 0.098, green: 0.537, blue: 0.459)

    var body: some View {
        GeometryReader { viewport in
            ScrollView {
                TimelineView(.periodic(from: .now, by: 1)) { tick in
                    arrivals(tick.date, top: viewport.safeAreaInsets.top, width: viewport.size.width)
                        .padding(.bottom, viewport.safeAreaInsets.bottom)
                }
            }
            // 仅滚动内容延伸到状态栏，外层返回按钮和刷新提示仍在安全区内。
            .ignoresSafeArea(.container, edges: .vertical)
        }
        .background(Color(uiColor: .systemBackground))
        .overlay(alignment: .top) {
            if refreshing {
                ProgressView().tint(green)
                    .frame(width: 42,height: 42)
                    .background(.white,in: Circle()).shadow(radius: 3)
                    .padding(.top,12)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .accessibilityLabel("正在刷新校车位置")
            }
        }
        .animation(.easeInOut(duration: 0.22),value: refreshing)
        // 返回按钮固定在滚动区上层，底部快捷入口打开时不显示返回按钮。
        .overlay(alignment: .topLeading) {
            if pushed {
                CampusIconAction(label: "返回", action: { dismiss() }) {
                    Image(systemName: "chevron.left").font(.title2.weight(.medium))
                }
                .background(Color(uiColor: .systemBackground), in: Circle())
                .shadow(color: .black.opacity(0.14), radius: 4, y: 2)
                .padding(12)
            }
        }
        .overlay {
            if !selection.isEmpty {
                BusDetails(ids: $selection, fleet: fleet ?? [],stop: stop)
            }
        }
        // 即使下一次轮询仍在等待网络，超时的车辆也要从地图、站点图和详情中同时移除。
        .task(id: fleet?.map(\.expiresAt).min()) {
            guard let expiry = fleet?.map(\.expiresAt).min() else { return }
            do {
                try await Task.sleep(for: .seconds(max(0,expiry.timeIntervalSinceNow)))
                try Task.checkCancellation()
                let now = Date()
                fleet = fleet?.filter { $0.expiresAt > now }
            } catch { return }
        }
        .task(id: "\(phase)-\(refresh)") {
            guard phase == .active else {
                location.stop()
                let now = Date()
                fleet = fleet?.filter { $0.expiresAt > now }.map { $0.suspendTracking(now) }
                return
            }
            location.start()
            await poll()
        }
        .onAppear { line = 0 }
        .onDisappear { location.stop() }
    }

    @ViewBuilder private func arrivals(_ now: Date, top: CGFloat, width: CGFloat) -> some View {
        // 地图和点击保留全部有效车辆，方向筛选只用于到站信息和站点图。
        let mapBuses = (fleet ?? []).filter { $0.expiresAt > now }
        let visible = mapBuses.filter { $0.direction == direction || $0.direction == 0 }
        let next = visible.filter { !$0.waiting && $0.direction == direction }.min { $0.remaining(stop) < $1.remaining(stop) }
        VStack(spacing: 16) {
            BusMap(stop: stop, vehicles: mapBuses, direction: direction, top: top, camera: $camera,
                   selection: $selection, userPoint: location.point, selectStop: { terminal = false; selected = $0 })
                .frame(height: width / 1.14 + top)
                .overlay(alignment: .bottomTrailing) {
                    HStack(spacing: 8) {
                        CampusIconAction(label: "复位地图", action: { camera = BusCamera() }) {
                            Image(systemName: "scope").font(.title2)
                        }.background(.white,in: Circle())
                        CampusRefreshAction(label: "刷新校车位置", enabled: !refreshing) {
                            refreshing = true
                            // 轮询在途时共用当前请求，避免并发刷新。
                            if !fetching { refresh += 1 }
                        }.background(.white,in: Circle())
                    }.foregroundStyle(.black).padding(12)
                }
            VStack(alignment: .leading,spacing: 10) {
                HStack {
                    Text("湖南农业大学校内专线").font(.system(size: 21,weight: .black))
                    Text(line == 0 ? "顺时针" : "逆时针").font(.subheadline).foregroundStyle(green)
                        .padding(5).background(green.opacity(0.08),in: RoundedRectangle(cornerRadius: 5))
                }
                HStack {
                    Text("丰泽公寓 → 丰泽公寓")
                    Spacer()
                    Button("⇄  换向") { line = 1-line }.buttonStyle(.bordered)
                }
                Text("票价 1 元    全线 \(order.count) 站    全程约 \(loopLength/1000, specifier: "%.1f") 公里").foregroundStyle(.secondary)
                Text(busStops[stop] ?? "").font(.title3.bold()).padding(.top,8)
                VStack(alignment: .leading,spacing: 6) {
                    if failed { Text("校车刷新失败，15 秒后重试") }
                    if fleet == nil && !failed { ProgressView() }
                    else if let next {
                        Text("预计 \(next.eta(stop)) 分钟到站").font(.headline).foregroundStyle(green)
                        Text("最近车辆 · \(next.id) 号车").foregroundStyle(.secondary)
                    }
                    else if !visible.isEmpty && visible.allSatisfy({ $0.waiting }) { Text("等待校车定位更新") }
                    else if !visible.isEmpty { Text("正在判断行驶方向") }
                    else if !failed { Color.clear.frame(height: 120).recordEmpty(true,"bus","暂无校车") }
                }.frame(maxWidth: .infinity,alignment: .leading).padding(14)
                    .background(Color.gray.opacity(0.055),in: RoundedRectangle(cornerRadius: 10))
                    .overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.gray.opacity(0.12)))
            }.padding(.horizontal,20)
            stations(visible)
        }
    }

    // 与 Android 共用相同的圆心偏移、针尖和圆孔比例。
    private func endpointPin(active: Bool) -> some View {
        Canvas { context, size in
            let r = size.width / 2
            let headY = r * 0.84
            func circle(_ radius: CGFloat, y: CGFloat) -> Path {
                Path(ellipseIn: CGRect(x: r-radius, y: y-radius, width: radius*2, height: radius*2))
            }
            context.fill(circle(r, y: r), with: .color(green))
            context.fill(circle(r * 0.48, y: headY), with: .color(.white))
            var tip = Path()
            tip.move(to: CGPoint(x: r * 0.59, y: r * 1.08))
            tip.addLine(to: CGPoint(x: r, y: r * 1.68))
            tip.addLine(to: CGPoint(x: r * 1.41, y: r * 1.08))
            tip.closeSubpath()
            context.fill(tip, with: .color(.white))
            context.fill(circle(r * 0.18, y: headY), with: .color(green))
        }
        .frame(width: active ? 26 : 20, height: active ? 26 : 20)
    }

    private func stations(_ vehicles: [Shuttle]) -> some View {
        let buses = vehicles.filter { $0.direction == direction }
        let rail = BusRail(order,direction)
        // 用位置区分同站的起点和终点，避免重复 ID 和选中终点后跳回起点。
        let route = order + [2]
        let selectedIndex = terminal ? order.count : (order.firstIndex(of: stop) ?? 0)
        return ScrollViewReader { reader in
            ScrollView(.horizontal,showsIndicators: false) {
                HStack(alignment: .top,spacing: 0) {
                    ForEach(route.indices,id: \.self) { index in
                        let i = route[index]
                        let active = index == selectedIndex
                        Button { terminal = index == order.count; selected = i } label: {
                            VStack(spacing: 3) {
                                ZStack {
                                    Rectangle().fill(green).frame(height: 6)
                                        .padding(.leading,index == 0 ? 32 : 0)
                                        .padding(.trailing,index == order.count ? 32 : 0)
                                    if index == 0 || index == route.count - 1 {
                                        endpointPin(active: active)
                                    } else {
                                        busArrow.fill(.white).frame(width: 10,height: 6)
                                    }
                                }.frame(height: 26)
                                Text((busStops[i] ?? "").map { String($0) }.joined(separator: "\n"))
                                    .font(active ? .title3.bold() : .body)
                                    .foregroundStyle(active ? Color.primary : Color.secondary)
                                    .frame(maxWidth: .infinity)
                                    .overlay(alignment: .topTrailing) {
                                        if i == location.nearest {
                                            Text("离\n我\n最\n近").font(.caption).foregroundStyle(green)
                                                .fixedSize().padding(.trailing,3)
                                        }
                                    }
                            }.frame(width: 64).contentShape(Rectangle())
                        }.buttonStyle(.plain).id(index)
                    }
                }
                .padding(.top,30)
                .overlay(alignment: .topLeading) {
                    // 同一里程动画同步驱动地图和路线图。换向已反转站序，车头始终向右。
                    let active = phase == .active && buses.contains { $0.motion.active(Date()) }
                    TimelineView(.animation(paused: !active)) { tick in
                        Canvas { context,size in
                            let now = active ? tick.date : Date()
                            for bus in buses {
                                let index = rail.index(at: bus.motion.at(now))
                                let center = CGPoint(x: 32+64*index,y: size.height/2)
                                ShuttlePaint.draw(context,at: center,bus: bus,angle: 0,zoom: 1,selected: false)
                            }
                        }
                    }
                    .frame(height: 30).allowsHitTesting(false)
                    .accessibilityLabel(buses.map { $0.waiting ? "\($0.id) 号校车等待定位" : "\($0.id) 号校车驶向\(busStops[$0.nextStop ?? -1] ?? "")" }.joined(separator: "，"))
                }
            }.task(id: "\(line)-\(selectedIndex)") { reader.scrollTo(selectedIndex,anchor: .center) }
        }
    }

    private func poll() async {
        var request = URLRequest(url: URL(string: "https://bus.jingzhixx.com/index.php/api/device/busGps")!, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 8)
        request.httpMethod = "POST"
        request.httpShouldHandleCookies = false
        while !Task.isCancelled {
            fetching = true
            let started = Date()
            do {
                let (data,response) = try await URLSession.shared.data(for: request)
                try Task.checkCancellation()
                guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw CampusError.invalidResponse }
                fleet = try Shuttle.decode(data, old: fleet ?? [])
                failed = false
            } catch {
                if Task.isCancelled { return }
                let now = Date()
                fleet = fleet?.filter { $0.expiresAt > now }.map { $0.hold(now) }
                failed = true
            }
            fetching = false
            // 只为手动请求保留最短反馈时间，轮询不弹出进度圈。
            if refreshing {
                let remaining = max(0, 0.55 - Date().timeIntervalSince(started))
                try? await Task.sleep(for: .seconds(remaining))
                if Task.isCancelled { return }
                refreshing = false
            }
            try? await Task.sleep(for: .seconds(failed ? 15 : 3))
        }
    }
}

// 与 6 点宽的绿色线芯齐平，闭合路径避免尖端出现接缝。
var busArrow: Path {
    var path = Path()
    path.addLines([CGPoint(x: 0,y: 0), CGPoint(x: 4,y: 0), CGPoint(x: 10,y: 3),
                   CGPoint(x: 4,y: 6), CGPoint(x: 0,y: 6), CGPoint(x: 6,y: 3)])
    path.closeSubpath()
    return path
}


private struct ShuttlePreview: View {
    let bus: Shuttle
    @State private var orbit = ShuttleOrbit()
    @GestureState private var drag = CGSize.zero

    var body: some View {
        GeometryReader { geo in
            let view = orbit.drag(drag,in: geo.size)
            Canvas { context,size in
                let center = CGPoint(x: size.width/2,y: size.height/2)
                ShuttlePaint.draw(context,at: center,bus: bus,angle: 0,zoom: 4,selected: false,orbit: view,size: size)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 3)
                .updating($drag) { value,state,_ in state = value.translation }
                .onEnded { orbit = orbit.drag($0.translation,in: geo.size) })
            .onTapGesture(count: 2) { orbit = ShuttleOrbit() }
            .accessibilityLabel("\(bus.id) 号校车模型")
        }.frame(minHeight: 78,idealHeight: 160,maxHeight: 160)
    }
}

private struct BusDetails: View {
    @Binding var ids: [Int]
    let fleet: [Shuttle]
    let stop: Int

    var body: some View {
        let bus = fleet.first { $0.id == ids.first }
        ZStack {
            Color.black.opacity(0.28).ignoresSafeArea().onTapGesture { ids = [] }
            VStack(spacing: 16) {
                Text(ids.count == 1 ? "\(ids[0]) 号校车" : "选择校车").font(.title2.bold())
                if ids.count == 1, let bus { ShuttlePreview(bus: bus).id(bus.id) }
                ScrollView {
                    VStack(spacing: 12) {
                        if ids.count > 1 {
                            ForEach(ids,id: \.self) { id in
                                let item = fleet.first { $0.id == id }
                                Button("\(id) 号校车 · \(item?.directionText ?? "位置已失效")") { ids = [id] }
                                    .disabled(item == nil).frame(minHeight: 44)
                            }
                        } else if let bus {
                            LabeledContent("行驶状态",value: bus.waiting ? "等待定位" : bus.parked ? "停车中" : "行驶中")
                            LabeledContent("行驶方向",value: bus.directionText)
                            LabeledContent(bus.waiting ? "最后位置" : "当前位置",value: bus.nearby + "附近")
                            if let next = bus.nextStop {
                                LabeledContent("下一站",value: busStops[next] ?? "")
                                LabeledContent("距所选站点",value: "\(Int(bus.remaining(stop))) 米")
                                LabeledContent("预计到站",value: "\(bus.eta(stop)) 分钟")
                            }
                        } else { Text("车辆位置已失效") }
                    }
                }.frame(maxHeight: ids.count > 1 ? min(CGFloat(ids.count)*56,300) : (bus == nil ? 52 : 204))
                Button("关闭") { ids = [] }.frame(minHeight: 44)
            }
            .padding(20).frame(maxWidth: 380).campusGlass().padding(20)
        }.accessibilityAddTraits(.isModal)
    }
}
