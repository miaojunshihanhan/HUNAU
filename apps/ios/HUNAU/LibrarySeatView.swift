import SwiftUI
import MetalKit

// 每段动画使用独立的显示时钟，取消或切换场景时释放回调。
@MainActor final class LibraryDisplayClock:NSObject {
    private var link:CADisplayLink?
    private var continuation:AsyncStream<Double>.Continuation?
    func ticks(_ fps:Int) -> AsyncStream<Double> {
        let stream = AsyncStream<Double>(bufferingPolicy:.bufferingNewest(1)) { continuation = $0 }
        let timer = CADisplayLink(target:self,selector:#selector(tick(_:)))
        timer.preferredFramesPerSecond = fps
        timer.add(to:.main,forMode:.common)
        link = timer
        return stream
    }
    @objc private func tick(_ timer:CADisplayLink) { continuation?.yield(timer.targetTimestamp) }
    func stop() {
        link?.invalidate()
        link = nil
        continuation?.finish()
        continuation = nil
    }
}

private struct LibrarySoftware:View {
    let mesh:LibraryMesh
    let frame:LibraryFrame
    var body:some View {
        Canvas(rendersAsynchronously:true) { g,_ in
            var faces = [(CGFloat,Path,Color)]()
            let a = frame.camera
            for (k,group) in frame.groups(simple:true).enumerated() where !group.isEmpty {
                let m = mesh.parts[k]
                for v in group {
                    let cs:Float = cos(v.w), sn:Float = sin(v.w)
                    for i in stride(from:0,to:m.count,by:30) {
                        var p = Path(),depth:CGFloat = 0
                        for j in stride(from:i,to:i+30,by:10) {
                            let localX:Float = m[j]*(v.y > 0 ? v.y : 1)
                            let localZ:Float = m[j+2]
                            let rotatedX:Float = localX*cs + localZ*sn
                            let rotatedZ:Float = localZ*cs - localX*sn
                            let x = CGFloat(rotatedX + v.x)
                            let y = CGFloat(m[j+1]+min(v.y,0))
                            let z = CGFloat(rotatedZ + v.z)
                            let point = frame.project(x,y,z)
                            if i == j { p.move(to:point) } else { p.addLine(to:point) }
                            depth += (z*cos(a.yaw)-x*sin(a.yaw))*cos(a.pitch)+y*sin(a.pitch)
                        }
                        p.closeSubpath()
                        let l:Float = 0.83-0.14*m[i+3]+0.16*m[i+4]+0.08*m[i+5]
                        let color = Color(red:Double(m[i+6]*l),green:Double(m[i+7]*l),blue:Double(m[i+8]*l))
                        faces.append((depth,p,color))
                    }
                }
            }
            for face in faces.sorted(by:{ $0.0 < $1.0 }) { g.fill(face.1,with:.color(face.2)) }
        }
    }
}

struct LibrarySeatView:View {
    let map:LibraryGrid?
    let room:String
    let floor:String
    let live:Bool
    let flat:Bool
    let threeD:Bool
    let selected:String
    let focus:String
    @Binding var full:Bool
    let pick:(String)->Void
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.scenePhase) private var phase
    @State private var mesh:LibraryMesh?
    @State private var pipeline:LibraryPipeline?
    @State private var fallback = false
    @State private var failed = false
    @State private var ready = false
    @State private var retry = 0
    @State private var paused = false
    // 网格只由页面决定，旧动画完成时不得再把上一个房间写回当前画面。
    private var grid:LibraryGrid? { map?.valid == true ? map : nil }
    // 入场先推进建筑镜头；只保存动画阶段，不缓存上一次的房间。
    @State private var roomVisible = false
    private var shown:LibraryGrid? { roomVisible ? grid : nil }
    private struct SceneKey:Equatable {
        let room:String
        let floor:String
        let flat:Bool
        let valid:Bool
        let focus:String
    }
    private var sceneKey:SceneKey {
        SceneKey(room:room,floor:floor,flat:flat,valid:grid != nil,focus:focus)
    }
    @State private var previousScene:SceneKey?
    @State private var cam = LibraryCamera()
    @State private var previous = CGSize.zero
    @State private var magnification:CGFloat = 1
    @State private var motion:Task<Void,Never>?
    @State private var size = CGSize.zero
    @State private var moving = false
    @State private var opacity = 1.0
    private var level:Float {
        let n = floorNumber(floor)
        return (1...4).contains(n) ? Float(n) : 0
    }
    private var frame:LibraryFrame {
        LibraryFrame(grid:shown,camera:cam,size:size,corridor:room.contains("走廊"),flat:flat,level:level)
    }
    private var spinning:Bool { phase == .active && !reduced && !paused && shown == nil && level == 0 && !moving }
    var body:some View {
        GeometryReader { geo in
            ZStack(alignment:.bottomTrailing) {
                ZStack {
                    if fallback,let mesh { LibrarySoftware(mesh:mesh,frame:frame) }
                    else if let pipeline {
                        LibraryMetal(pipeline:pipeline,frameData:frame) { ok in
                            if ok { if !ready { ready = true } } else { fallback = true }
                        }
                    }
                    if live && shown != nil { labels.transition(.identity) }
                    if failed { Button("重新加载模型"){ retry += 1 } }
                    else if !ready && !fallback { ProgressView() }
                }
                .frame(maxWidth:.infinity,maxHeight:.infinity).clipped().opacity(opacity)
                .contentShape(Rectangle())
                .gesture(SpatialTapGesture(count:2).exclusively(before:SpatialTapGesture()).onEnded { event in
                    switch event {
                    case .first(let tap): tapAt(tap.location,true)
                    case .second(let tap): tapAt(tap.location,false)
                    }
                })
                .simultaneousGesture(DragGesture(minimumDistance:5).onChanged { drag in
                    guard !moving else { return }
                    paused = true; motion?.cancel()
                    let dx = drag.translation.width-previous.width
                    let dy = drag.translation.height-previous.height
                    previous = drag.translation
                    if flat || magnification != 1 {
                        cam = frame.dragged(dx,dy)
                    } else {
                        cam.yaw += dx*CGFloat.pi/max(1,size.width)
                        cam.pitch = min(1.54,max(shown == nil ? 0.08 : 0.48,cam.pitch+dy*1.6/max(1,size.height)))
                    }
                }.onEnded { _ in previous = .zero })
                .simultaneousGesture(MagnificationGesture().onChanged { amount in
                    guard !moving else { return }
                    paused = true; motion?.cancel()
                    let next = min(max(5,cam.zoom*150/max(0.01,frame.unit)),max(0.5,cam.zoom*amount/magnification))
                    if shown == nil { cam.pan = CGSize(width:cam.pan.width*next/cam.zoom,height:cam.pan.height*next/cam.zoom) }
                    cam.zoom = next
                    magnification = amount
                }.onEnded { _ in magnification = 1 })
                if full && live && threeD && !moving && !failed && (ready || fallback),let grid = shown {
                    VStack(alignment:.leading,spacing:8) {
                        HStack(spacing:7) {
                            Circle().fill(Color(red:0.67,green:0.94,blue:0.74)).frame(width:18,height:18)
                            Text("空闲 \(grid.seats.filter(\.available).count)")
                        }
                        HStack(spacing:7) {
                            Text("×").foregroundStyle(.black).frame(width:18,height:18).background(Color.gray,in:Circle())
                            Text("已占用")
                        }
                        HStack(spacing:7) {
                            Text("–").foregroundStyle(.black).frame(width:18,height:18).background(Color(white:0.83),in:Circle())
                            Text("不可用")
                        }
                    }.font(.caption.weight(.medium)).padding(.horizontal,12).padding(.vertical,10)
                        .campusGlass(radius:16).padding(12)
                        .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topTrailing).allowsHitTesting(false)
                }
                HStack(spacing:0) {
                    if grid == nil && !reduced && level == 0 {
                        CampusIconAction(label:paused ? "继续旋转" : "暂停旋转",action:{paused.toggle()}) {
                            Image(systemName:paused ? "play.fill" : "pause.fill")
                        }
                    }
                    CampusIconAction(label:"复位",action:{paused = true;transition(reset:true)}) { Image(systemName:"arrow.counterclockwise") }
                    CampusIconAction(label:full ? "收起" : "全屏",action:{full.toggle()}) {
                        Image(systemName:full ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                    }
                }.font(.system(size:17,weight:.medium)).campusGlass(radius:24).padding(4)
            }
            .onAppear { size = geo.size }
            .onChange(of:geo.size) { size = $0 }
        }
        .task(id:retry) { await load() }
        // 以当前场景启动任务，避免单参数 onChange 的闭包拿到切换前的房间和焦点。
        .task(id:sceneKey) {
            guard !Task.isCancelled else { return }
            let old = previousScene
            previousScene = sceneKey
            if let old,old.focus != focus && old.room == room && old.valid == sceneKey.valid &&
                old.flat == flat && !moving {
                locate()
            } else { transition(immediate:old == nil) }
        }
        .onChange(of:phase) { state in
            if state == .active { if moving { transition() } }
            else { motion?.cancel() }
        }
        .onDisappear { motion?.cancel() }
        .task(id:spinning) {
            guard spinning else { return }
            var last = CACurrentMediaTime()
            let clock = LibraryDisplayClock()
            defer { clock.stop() }
            for await now in clock.ticks(fallback ? 10 : 30) {
                guard !Task.isCancelled else { return }
                cam.yaw += CGFloat(now-last)*CGFloat.pi/30
                last = now
            }
        }
    }
    private func load() async {
        failed = false; ready = false; fallback = false
        do {
            let data = try await Task.detached { try LibraryMesh() }.value
            mesh = data
            pipeline = await Task.detached { () -> LibraryPipeline? in
                guard let device = MTLCreateSystemDefaultDevice() else { return nil }
                return try? LibraryPipeline(device,data)
            }.value
            if pipeline == nil { fallback = true;return }
            try await Task.sleep(nanoseconds:3_000_000_000)
            if !ready { fallback = true }
        } catch { if !Task.isCancelled { failed = true } }
    }
    private var labels:some View {
        let f = frame
        return Canvas { g,_ in
            for c in f.grid?.seats ?? [] {
                let p = f.seat(c)
                let active = selected == c.number
                let radius = min(17,f.unit*(active ? 0.32 : 0.23))
                let color = active ? HUNAUColors.action : (c.available ? Color(red:0.67,green:0.94,blue:0.74) : c.label == "已占用" ? Color.gray : Color(white:0.83))
                let circle = CGRect(x:p.x-radius,y:p.y-radius,width:radius*2,height:radius*2)
                g.fill(Path(ellipseIn:circle),with:.color(color))
                if f.unit >= 35 {
                    let title = c.available ? c.number : c.label == "已占用" ? "×" : "–"
                    let label = Text(title).font(.system(size:min(14,f.unit*0.17),weight:.semibold)).foregroundColor(active ? .white : .black)
                    g.draw(label,at:p)
                }
            }
        }.allowsHitTesting(false)
    }
    private func tapAt(_ point:CGPoint,_ double:Bool) {
        guard !moving else { return }
        if let c = frame.hit(point) {
            if !double && live && frame.unit >= 52 && c.available { pick(c.number) }
            center(c)
        } else if double { paused = true;cam.zoom = min(cam.zoom*1.6,8) }
    }
    private func locate() {
        if let c = shown?.seats.first(where:{$0.number == focus}) { center(c) }
    }
    private func center(_ c:LibraryCell) {
        let f = frame
        guard f.grid != nil,f.unit > 0 else { return }
        let dest = f.focused(c,zoom:cam.zoom*max(1,70/f.unit))
        motion?.cancel()
        motion = Task { await move(dest,0.35) }
    }
    private func transition(reset:Bool = false,immediate:Bool = false) {
        motion?.cancel()
        let entering = grid != nil
        let target = entering ? LibraryCamera(yaw:flat ? 0 : -0.22,pitch:flat ? .pi/2 : 0.94) :
            LibraryCamera(yaw:level > 0 ? 0 : -0.31)
        if immediate || reduced || reset && roomVisible != entering {
            moving = false
            roomVisible = entering
            cam = target
            opacity = 1
            if !reset { locate() }
            return
        }
        moving = true
        if !entering && roomVisible {
            // 退出时立即解除座位焦点，从建筑特写拉回全景。
            roomVisible = false
            cam = target
            cam.zoom = 2.5
            opacity = 0.45
        }
        motion = Task {
            guard !Task.isCancelled else { return }
            if entering && !roomVisible {
                var close = cam
                close.zoom = max(2.5,cam.zoom*1.25)
                close.pan = .zero
                await move(close,0.42,fade:0.4)
                guard !Task.isCancelled else { return }
                roomVisible = true
                cam = target
                cam.zoom = 0.7
            }
            await move(target,0.4)
            guard !Task.isCancelled else { return }
            moving = false
            if !reset { locate() }
        }
    }
    private func move(_ dest:LibraryCamera,_ duration:Double,fade:Double = 1) async {
        guard !Task.isCancelled else { return }
        if reduced { cam = dest; opacity = fade; return }
        let start = CACurrentMediaTime(),old = cam,initialOpacity = opacity
        let clock = LibraryDisplayClock()
        defer { clock.stop() }
        for await now in clock.ticks(60) {
            guard !Task.isCancelled else { return }
            let t = min(1,max(0,(now-start)/duration))
            let k = CGFloat(t*t*(3-2*t))
            cam.yaw = old.yaw+(dest.yaw-old.yaw)*k
            cam.pitch = old.pitch+(dest.pitch-old.pitch)*k
            cam.zoom = old.zoom+(dest.zoom-old.zoom)*k
            cam.pan = CGSize(width:old.pan.width+(dest.pan.width-old.pan.width)*k,height:old.pan.height+(dest.pan.height-old.pan.height)*k)
            cam.pivot = CGPoint(x:old.pivot.x+(dest.pivot.x-old.pivot.x)*k,
                                y:old.pivot.y+(dest.pivot.y-old.pivot.y)*k)
            cam.pivotHeight = old.pivotHeight+(dest.pivotHeight-old.pivotHeight)*k
            opacity = initialOpacity+(fade-initialOpacity)*Double(k)
            if t >= 1 { return }
        }
    }
}
