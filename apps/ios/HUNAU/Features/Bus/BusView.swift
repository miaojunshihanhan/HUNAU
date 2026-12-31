import Combine
import SwiftUI
import CoreLocation

struct BusView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.isPushedService) private var pushed
    @Environment(\.scenePhase) private var phase
    @StateObject private var location = BusLocation()
    @State private var selected: Int?
    @State private var line = 0
    @State var fleet: [Shuttle]?
    @State var failed = false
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
    @State var fetching = false
    @State private var refresh = 0
    @State var refreshing = false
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
