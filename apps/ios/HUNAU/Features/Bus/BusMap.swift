import SwiftUI
import UIKit

struct BusCamera: Equatable {
    var zoom: CGFloat = 1
    var x: CGFloat = 0
    var y: CGFloat = 0
}

struct BusTile: Hashable {
    let x, y, level: Int
    var url: String {
        "https://wprd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=7&x=\(x)&y=\(y)&z=\(level)"
    }
}

// 与 Android 使用相同的校园米制坐标，旋转屏幕和换瓦片时保留视口中心。
struct BusViewport {
    let camera: BusCamera
    let size: CGSize
    let top: CGFloat
    var scale: CGFloat { max(size.width,1)/1000*camera.zoom }
    var middleY: CGFloat { (size.height+top)/2 }
    var originX: CGFloat { size.width/2-camera.x*scale }
    var originY: CGFloat { middleY+camera.y*scale }
    func point(_ p: BusPoint) -> CGPoint {
        CGPoint(x: originX+CGFloat(p.x)*scale,y: originY-CGFloat(p.y)*scale)
    }
    func change(from a: CGPoint, to b: CGPoint, by factor: CGFloat) -> BusCamera {
        let z = min(4,max(0.72,camera.zoom*factor))
        let next = scale*z/camera.zoom
        let x = (a.x-originX)/scale-(b.x-size.width/2)/next
        let y = (originY-a.y)/scale+(b.y-middleY)/next
        return BusCamera(zoom: z,x: min(550,max(-550,x)),y: min(550,max(-550,y)))
    }

    // 校园原点在高德 16 级瓦片中的坐标，每升一级瓦片边长减半。
    private var level: Int { camera.zoom >= 3 ? 18 : (camera.zoom >= 1.5 ? 17 : 16) }
    private var multiplier: CGFloat { CGFloat(1 << (level-16)) }
    var side: CGFloat { 539.2*scale/multiplier }
    var left: CGFloat { 53354.024505*multiplier-originX/side }
    var north: CGFloat { 27417.443387*multiplier-originY/side }
    var tiles: [BusTile] {
        guard size.width > 0, size.height > 0 else { return [] }
        var result = [BusTile]()
        for y in Int(floor(north))...Int(floor(north+size.height/side)) {
            for x in Int(floor(left))...Int(floor(left+size.width/side)) {
                result.append(BusTile(x: x,y: y,level: level))
            }
        }
        return result
    }
}

private struct CampusTile: View {
    let tile: BusTile
    let cache: NSCache<NSString,UIImage>
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image { Image(uiImage: image).resizable() }
            else { Color.clear }
        }.task(id: tile) {
            let key = tile.url as NSString
            if let hit = cache.object(forKey: key) { image = hit; return }
            guard let url = URL(string: tile.url) else { return }
            while !Task.isCancelled {
                do {
                    let (data,response) = try await URLSession.shared.data(from: url)
                    try Task.checkCancellation()
                    if (response as? HTTPURLResponse)?.statusCode == 200, let bitmap = UIImage(data: data) {
                        cache.setObject(bitmap,forKey: key)
                        image = bitmap
                        return
                    }
                } catch { if Task.isCancelled { return } }
                try? await Task.sleep(for: .seconds(15))
            }
        }
    }
}

func labelStops(_ selected: Int, _ zoom: CGFloat) -> [Int] {
    let priority = [9,17,0,21,2,6,15,10,4,5,11,16]
    let count = zoom < 0.95 ? 2 : zoom < 1.35 ? 4 : zoom < 1.8 ? 8 : priority.count
    return [selected] + priority.prefix(count).filter { $0 != selected }
}

struct BusMap: View {
    let stop: Int
    let vehicles: [Shuttle]
    let direction: Int
    let top: CGFloat
    @Binding var camera: BusCamera
    @Binding var selection: [Int]
    let userPoint: BusPoint?
    let selectStop: (Int) -> Void
    @State private var cache: NSCache<NSString,UIImage> = {
        let value = NSCache<NSString,UIImage>()
        value.countLimit = 32
        return value
    }()

    var body: some View {
        GeometryReader { geo in
            let viewport = BusViewport(camera: camera,size: geo.size,top: top)
            ZStack {
                // 每个可见瓦片只有一个任务，离开视口后自动取消。
                ForEach(viewport.tiles,id: \.self) { tile in
                    CampusTile(tile: tile,cache: cache)
                        .frame(width: viewport.side+1,height: viewport.side+1).opacity(0.72)
                        .position(x: (CGFloat(tile.x)+0.5-viewport.left)*viewport.side,
                                  y: (CGFloat(tile.y)+0.5-viewport.north)*viewport.side)
                }
                route(viewport)
                BusVehicles(viewport: viewport,vehicles: vehicles,direction: direction,selected: selection.count == 1 ? selection.first : nil)
                BusTouches(camera: $camera,top: top) { p in hit(p,viewport) }
            }.frame(width: geo.size.width,height: geo.size.height).clipped()
        }
        .background(Color(red: 0.94,green: 0.97,blue: 0.99))
        .overlay(alignment: .bottomLeading) {
            Text("© 高德地图").font(.caption2).foregroundStyle(.black).padding(6).allowsHitTesting(false)
        }
    }

    private func hit(_ p: CGPoint, _ view: BusViewport) -> () -> Void {
        let now = Date()
        let ids = vehicles.filter { bus in
            let q = view.point(alongLoop(bus.motion.at(now)))
            return abs(q.x-p.x) <= 24 && abs(q.y-p.y) <= 24
        }.map(\.id)
        if !ids.isEmpty { return { selection = ids } }
        func distance(_ index: Int) -> CGFloat {
            let q = view.point(busLoop[index])
            return hypot(q.x-p.x,q.y-p.y)
        }
        if let i = busStops.keys.min(by: { distance($0) < distance($1) }), distance(i) <= 24 { return { selectStop(i) } }
        return {}
    }

    private func route(_ viewport: BusViewport) -> some View {
        Canvas { context,size in
            let point = viewport.point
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
            }
            // 优先放置选中站，文字避开按钮、站点及其他名称，最大缩放保留全部站名。
            var occupied = busStops.keys.map { i in
                CGRect(x: point(busLoop[i]).x-6,y: point(busLoop[i]).y-6,width: 12,height: 12)
            }
            let controls = CGRect(x: size.width-122,y: size.height-64,width: 122,height: 64)
            occupied.append(controls)
            for i in labelStops(stop,viewport.camera.zoom) {
                let p = point(busLoop[i])
                guard (0...size.width).contains(p.x), (0...size.height).contains(p.y) else { continue }
                let label = context.resolve(Text(busStops[i] ?? "").font(.system(size: 12,weight: .bold)).foregroundColor(.black))
                let w = label.measure(in: size).width
                let right = CGPoint(x: p.x+12,y: p.y-9), left = CGPoint(x: p.x-12-w,y: p.y-9)
                var choices = [p.x < size.width/2 ? right : left,p.x < size.width/2 ? left : right,
                               CGPoint(x: p.x-w/2,y: p.y-30),CGPoint(x: p.x-w/2,y: p.y+12)].map {
                    CGRect(x: max(0,min(size.width-w,$0.x)),y: max(top,min(size.height-18,$0.y)),width: w,height: 18)
                }
                if controls.contains(p) {
                    choices.append(CGRect(x: max(0,min(size.width-w,p.x-w/2)),y: controls.minY-18,width: w,height: 18))
                }
                let free = choices.first { box in !occupied.contains { box.intersects($0) } }
                guard free != nil || i == stop || viewport.camera.zoom >= 4 else { continue }
                let box = free ?? choices.first(where: { !controls.intersects($0) }) ?? choices[0]
                occupied.append(box)
                context.fill(Path(roundedRect: box.insetBy(dx: -2,dy: 0),cornerRadius: 4),with: .color(.white.opacity(0.82)))
                context.draw(label,at: CGPoint(x: box.midX,y: box.midY))
            }
            context.fill(dot(busLoop[stop],9),with: .color(color))
            context.fill(dot(busLoop[stop],4),with: .color(.white))
            if let userPoint {
                let yellow = Color(red: 1,green: 0.77,blue: 0)
                context.fill(dot(userPoint,13),with: .color(yellow.opacity(0.27)))
                context.fill(dot(userPoint,9),with: .color(.white))
                context.fill(dot(userPoint,7),with: .color(yellow))
            }
        }
    }
}

extension Shuttle {
    func mapOpacity(_ direction: Int) -> Double { self.direction == -direction ? 0.6 : 1 }
}

private struct BusVehicles: View {
    let viewport: BusViewport
    let vehicles: [Shuttle]
    let direction: Int
    let selected: Int?
    @Environment(\.scenePhase) private var phase

    var body: some View {
        // 外层每秒检查一次是否仍有车在动，只有车辆画布需要逐帧更新。
        let active = phase == .active && vehicles.contains { $0.motion.active(Date()) }
        TimelineView(.animation(paused: !active)) { tick in
            Canvas { context,size in
                let bounds = CGRect(origin: .zero,size: size).insetBy(dx: -28,dy: -28)
                for bus in vehicles {
                    let pos = bus.motion.at(active ? tick.date : Date())
                    let p = viewport.point(alongLoop(pos))
                    if bounds.contains(p) {
                        func drawBus(_ layer: GraphicsContext) {
                            ShuttlePaint.draw(layer,at: p,bus: bus,angle: busAngle(pos,bus.direction),
                                              zoom: viewport.camera.zoom,selected: bus.id == selected)
                        }
                        let alpha = bus.mapOpacity(direction)
                        if alpha < 1 {
                            // 整车合成后再淡化，避免重叠部件叠加不透明度。
                            var faded = context
                            faded.opacity = alpha
                            faded.drawLayer { drawBus($0) }
                        } else {
                            drawBus(context)
                        }
                    }
                }
            }
        }
    }
}

// iOS 16 的 MagnificationGesture 没有手势中心，用 UIKit 取得双指焦点及平移量。
private struct BusTouches: UIViewRepresentable {
    @Binding var camera: BusCamera
    let top: CGFloat
    let tap: (CGPoint) -> () -> Void
    func makeCoordinator() -> Handler { Handler(self) }
    func updateUIView(_ view: UIView, context: Context) { context.coordinator.parent = self }
    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isMultipleTouchEnabled = true
        let handler = context.coordinator
        let single = UITapGestureRecognizer(target: handler,action: #selector(Handler.single(_:)))
        let double = UITapGestureRecognizer(target: handler,action: #selector(Handler.double(_:)))
        double.numberOfTapsRequired = 2
        single.require(toFail: double)
        let pan = UIPanGestureRecognizer(target: handler,action: #selector(Handler.pan(_:)))
        let pinch = UIPinchGestureRecognizer(target: handler,action: #selector(Handler.pinch(_:)))
        for gesture: UIGestureRecognizer in [single,double,pan,pinch] {
            gesture.delegate = handler
            view.addGestureRecognizer(gesture)
        }
        return view
    }

    final class Handler: NSObject, UIGestureRecognizerDelegate {
        var parent: BusTouches
        private var pendingTap: (() -> Void)?
        init(_ parent: BusTouches) { self.parent = parent }

        func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            g.view === other.view && (g is UIPinchGestureRecognizer || other is UIPinchGestureRecognizer)
        }
        func gestureRecognizer(_ g: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            // 手势从地图内部开始时，页面滚动等待地图识别；屏幕边缘交给系统返回。
            guard g is UIPanGestureRecognizer, let scroll = other.view as? UIScrollView else { return false }
            return other === scroll.panGestureRecognizer && g.view?.isDescendant(of: scroll) == true
        }
        func gestureRecognizer(_ g: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            guard let window = g.view?.window else { return true }
            guard touch.location(in: window).x > 20 else { return false }
            // 记录按下时命中的车号，双击判定结束后再展示详情，避免误选开走的车。
            if let tap = g as? UITapGestureRecognizer, tap.numberOfTapsRequired == 1 {
                pendingTap = parent.tap(touch.location(in: g.view))
            }
            return true
        }
        private func change(_ gesture: UIGestureRecognizer, factor: CGFloat, shift: CGPoint = .zero) {
            guard let view = gesture.view else { return }
            let p = gesture.location(in: view)
            let old = CGPoint(x: p.x-shift.x,y: p.y-shift.y)
            let viewport = BusViewport(camera: parent.camera,size: view.bounds.size,top: parent.top)
            parent.camera = viewport.change(from: old,to: p,by: factor)
        }
        @objc func single(_ g: UITapGestureRecognizer) { pendingTap?(); pendingTap = nil }
        @objc func double(_ g: UITapGestureRecognizer) { change(g,factor: 2) }
        @objc func pan(_ g: UIPanGestureRecognizer) {
            guard g.state == .began || g.state == .changed else { return }
            change(g,factor: 1,shift: g.translation(in: g.view))
            g.setTranslation(.zero,in: g.view)
        }
        @objc func pinch(_ g: UIPinchGestureRecognizer) {
            guard g.state == .began || g.state == .changed else { return }
            change(g,factor: g.scale)
            g.scale = 1
        }
    }
}
