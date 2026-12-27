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

private let busLoop = [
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
private let busStops = [0:"红旗市场",2:"丰泽公寓",4:"丰泽公寓南门",5:"修业广场",6:"金岸公寓",9:"图书馆",
                10:"东田径场",11:"芷兰二食堂",15:"二教南",16:"七教南",17:"西南角",21:"十三教"]
private let distances: [Double] = {
    var result = [0.0]
    for i in busLoop.indices {
        result.append(result[i] + busLoop[i].distance(busLoop[(i+1) % busLoop.count]))
    }
    return result
}()
private let loopLength = distances[busLoop.count]
private func ahead(_ d: Double) -> Double { (d + loopLength).truncatingRemainder(dividingBy: loopLength) }

struct Shuttle {
    let id: Int
    let point: BusPoint
    let pos: Double
    let direction: Int
    let moved: Date
    func remaining(_ stop: Int) -> Double { ahead((distances[stop]-pos)*Double(direction)) }
    func eta(_ stop: Int) -> Int {
        let meters = remaining(stop)
        let via = busStops.keys.filter { remaining($0) > 0 && remaining($0) < meters }.count
        return Int(ceil(meters/250 + Double(via)*0.25))
    }

    static func project(_ id: Int, _ p: BusPoint, _ heading: Double, _ speed: Double, _ previous: Shuttle?) -> Shuttle? {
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
            var direction = previous?.direction ?? 0
            if (10...110).contains(abs(delta)) { direction = delta > 0 ? 1 : -1 }
            else if speed >= 4 && abs(dot) > 0.65 { direction = dot > 0 ? 1 : -1 }
            match = Shuttle(id: id, point: p, pos: pos, direction: direction, moved: Date())
        }
        return match
    }

    static func decode(_ data: Data, old: [Shuttle]) throws -> [Shuttle] {
        guard let root = try JSONSerialization.jsonObject(with: data) as? CampusJSON,
              let payload = root["data"] as? CampusJSON,
              let gps = payload["gps_data"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        let offline = (payload["offline_buses"] as? [Any] ?? []).compactMap { item -> Int? in
            if let row = item as? CampusJSON { return Int(row.field("bus_id","id")) }
            return item as? Int
        }
        return gps.compactMap { r -> Shuttle? in
            guard let id = Int(r.field("bus_id")), id >= 0, !offline.contains(id),
                  !["1","true"].contains(r.field("stale")), let age = Double(r.field("age")), age < 30,
                  let lat = Double(r.field("lat")), lat.isFinite, let lng = Double(r.field("lng")), lng.isFinite else { return nil }
            let prev = old.first { $0.id == id && Date().timeIntervalSince($0.moved) < 60 }
            if r.field("status") == "2" { return prev }
            guard r.field("status") == "1" else { return nil }
            return project(id, BusPoint(lat: lat,lng: lng), Double(r.field("direct")) ?? .nan, Double(r.field("speed")) ?? 0, prev)
        }
    }
}

@MainActor private final class BusLocation: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    @Published var nearest: Int?
    private var active = false
    func start() {
        active = true
        manager.delegate = self
        locate()
    }
    func stop() { active = false; manager.stopUpdatingLocation() }
    private func locate() {
        guard active else { return }
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse: manager.requestLocation()
        default: nearest = nil
        }
    }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { locate() }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) { nearest = nil }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard active, let fix = locations.last?.coordinate else { return }
        // 仅在校内使用中心点的 WGS84 至 GCJ-02 偏移。
        let p = BusPoint(lat: fix.latitude-0.003170,lng: fix.longitude+0.005868)
        guard p.distance(busLoop[9]) < 3000 else { nearest = nil; return }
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
    @State private var updated: Date?
    @State private var failed = false
    private var direction: Int { line == 0 ? 1 : -1 }
    private var stop: Int { selected ?? location.nearest ?? 9 }
    private var order: [Int] {
        let keys = busStops.keys.sorted()
        // 环线起终点共用一个丰泽公寓站。
        let start = keys.firstIndex(of: 2) ?? 0
        return keys.indices.map { keys[(start + direction * $0 + keys.count) % keys.count] }
    }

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
        .task(id: "\(phase)-\(refresh)") {
            guard phase == .active else { location.stop(); return }
            location.start()
            await poll()
        }
        .onDisappear { location.stop() }
    }

    @ViewBuilder private func arrivals(_ now: Date, top: CGFloat, width: CGFloat) -> some View {
        let stale = updated.map { now.timeIntervalSince($0) > 90 } ?? false
        let visible: [Shuttle] = stale ? [] : (fleet ?? []).filter { $0.direction == direction || $0.direction == 0 }
        let next = visible.filter { $0.direction == direction }.min { $0.remaining(stop) < $1.remaining(stop) }
        VStack(spacing: 16) {
            BusMap(stop: stop, vehicles: visible, direction: direction, top: top)
                .frame(height: width / 1.14 + top)
                .overlay(alignment: .bottomTrailing) {
                    CampusRefreshAction(label: "刷新校车位置", enabled: !refreshing) {
                        refreshing = true
                        refresh += 1
                    }.foregroundStyle(.black).background(.white,in: Circle()).padding(12)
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
                    if stale { Text("数据已过期") }
                    else if fleet == nil && !failed { ProgressView() }
                    else if let next {
                        Text("预计 \(next.eta(stop)) 分钟到站").font(.headline).foregroundStyle(green)
                        Text("最近车辆 · \(next.id) 号车").foregroundStyle(.secondary)
                    }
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
        // 环线按剩余距离确定车辆即将驶入的站点。
        let upcoming = Set(vehicles.filter { $0.direction == direction }.compactMap { bus in
            order.min { bus.remaining($0) < bus.remaining($1) }
        })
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
                                Image(systemName: "bus.fill").foregroundStyle(green)
                                    .frame(height: 24).opacity(index != 0 && upcoming.contains(i) ? 1 : 0)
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
            }.task(id: "\(line)-\(selectedIndex)") { reader.scrollTo(selectedIndex,anchor: .center) }
        }
    }

    private func poll() async {
        var request = URLRequest(url: URL(string: "https://bus.jingzhixx.com/index.php/api/device/busGps")!, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 8)
        request.httpMethod = "POST"
        request.httpShouldHandleCookies = false
        while !Task.isCancelled {
            let started = Date()
            do {
                let (data,response) = try await URLSession.shared.data(for: request)
                try Task.checkCancellation()
                guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw CampusError.invalidResponse }
                fleet = try Shuttle.decode(data, old: fleet ?? [])
                updated = Date()
                failed = false
            } catch {
                if Task.isCancelled { return }
                failed = true
            }
            // 只为手动请求保留最短反馈时间，轮询不弹出进度圈。
            if refreshing {
                let remaining = max(0, 0.55 - Date().timeIntervalSince(started))
                try? await Task.sleep(for: .seconds(remaining))
                if Task.isCancelled { return }
                refreshing = false
            }
            try? await Task.sleep(for: .seconds(failed ? 15 : 10))
        }
    }
}

// 与 6 点宽的绿色线芯齐平，闭合路径避免尖端出现接缝。
private var busArrow: Path {
    var path = Path()
    path.addLines([CGPoint(x: 0,y: 0), CGPoint(x: 4,y: 0), CGPoint(x: 10,y: 3),
                   CGPoint(x: 4,y: 6), CGPoint(x: 0,y: 6), CGPoint(x: 6,y: 3)])
    path.closeSubpath()
    return path
}

private struct BusMap: View {
    let stop: Int
    let vehicles: [Shuttle]
    let direction: Int
    let top: CGFloat
    var body: some View {
        GeometryReader { geo in
            let scale = geo.size.width / 1000
            let side = 539.2 * scale
            let originY = (geo.size.height + top) / 2
            ZStack {
                ForEach(0..<6, id: \.self) { i in
                    let url = "https://wprd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=7&x=\(53353+i%2)&y=\(27416+i/2)&z=16"
                    AsyncImage(url: URL(string: url)) { image in image.resizable() } placeholder: { Color.clear }
                        .frame(width: side+1,height: side+1).opacity(0.72)
                        .position(x: geo.size.width/2+(CGFloat(i%2)-0.524505)*side,
                                  y: originY+(CGFloat(i/2)-0.943387)*side)
                }
                Canvas { context,size in
                    func point(_ p: BusPoint) -> CGPoint {
                        CGPoint(x: size.width/2+p.x*scale,y: originY-p.y*scale)
                    }
                    let color = Color(red: 0, green: 0.51, blue: 0.37)
                    var route = Path()
                    route.addLines(busLoop.map(point))
                    route.closeSubpath()
                    context.stroke(route,with: .color(color),style: StrokeStyle(lineWidth: 9,lineJoin: .round))
                    context.stroke(route,with: .color(Color(red: 0,green: 0.76,blue: 0.54)),style: StrokeStyle(lineWidth: 6,lineJoin: .round))
                    for i in busLoop.indices {
                        let a = point(busLoop[i]), b = point(busLoop[(i+1)%busLoop.count])
                        guard hypot(b.x-a.x,b.y-a.y) > 34 else { continue }
                        var arrow = context
                        arrow.translateBy(x: (a.x+b.x)/2,y: (a.y+b.y)/2)
                        arrow.rotate(by: .radians(atan2(Double(b.y-a.y),Double(b.x-a.x)) + (direction == 1 ? 0 : .pi)))
                        arrow.translateBy(x: -5,y: -3)
                        arrow.fill(busArrow,with: .color(.white))
                    }
                    func dot(_ p: BusPoint, _ radius: CGFloat) -> Path {
                        let center = point(p)
                        return Path(ellipseIn: CGRect(x: center.x-radius,y: center.y-radius,width: radius*2,height: radius*2))
                    }
                    for i in busStops.keys {
                        context.fill(dot(busLoop[i],5),with: .color(.black))
                        context.fill(dot(busLoop[i],3.5),with: .color(.white))
                        let p = point(busLoop[i]), q = point(busLoop[stop])
                        if i == stop || ([0,9,17,21].contains(i) && hypot(p.x-q.x,p.y-q.y) > 70) {
                            let left = p.x < size.width/2
                            let label = Text(busStops[i] ?? "").font(.caption.bold()).foregroundColor(.black)
                            context.draw(label,at: CGPoint(x: p.x + (left ? 12 : -12),y: p.y),anchor: left ? .leading : .trailing)
                        }
                    }
                    context.fill(dot(busLoop[stop],9),with: .color(color))
                    context.fill(dot(busLoop[stop],4),with: .color(.white))
                    for vehicle in vehicles {
                        context.fill(dot(vehicle.point,13),with: .color(.white))
                        var icon = context.resolve(Image(systemName: "bus.fill"))
                        icon.shading = .color(color)
                        context.draw(icon,at: point(vehicle.point))
                    }
                }
            }.frame(width: geo.size.width,height: geo.size.height).clipped()
        }
            .background(Color(red: 0.94,green: 0.97,blue: 0.99))
            .overlay(alignment: .bottomLeading) { Text("© 高德地图").font(.caption2).foregroundStyle(.black).padding(6) }
    }
}
