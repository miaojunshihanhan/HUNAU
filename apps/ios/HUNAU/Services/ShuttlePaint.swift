import SwiftUI

// 拖过一整幅预览等于水平旋转一周，夹角独立于定位航向。
struct ShuttleOrbit {
    var yaw = 0.55
    var tilt: CGFloat = 0.5
    func drag(_ delta: CGSize, in size: CGSize) -> ShuttleOrbit {
        let dx = Double(delta.width/max(size.width,1))
        let dy = delta.height/max(size.height,1)
        return ShuttleOrbit(yaw: yaw - dx*2*Double.pi,tilt: min(0.88,max(0.32,tilt+dy*0.7)))
    }
}

// 车身坐标原点位于车顶中心，纵向 ±18，横向 ±7.6。两端共用同一组面坐标和投影规则。
enum ShuttlePaint {
    private struct Part {
        let path: Path
        let ink: GraphicsContext.Shading
        let detail: Bool
    }

    private static func color(_ rgb: Int) -> Color {
        Color(red: Double(rgb >> 16)/255, green: Double((rgb >> 8) & 255)/255, blue: Double(rgb & 255)/255)
    }

    private static func box(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat,
                            _ a: Int, _ b: Int? = nil, detail: Bool = false) -> Part {
        let path = Path(roundedRect: CGRect(x: x,y: y,width: w,height: h), cornerRadius: r)
        var ink = GraphicsContext.Shading.color(color(a))
        if let b {
            ink = .linearGradient(Gradient(colors: [color(a), color(b)]),
                                  startPoint: CGPoint(x: x,y: y), endPoint: CGPoint(x: x,y: y+h))
        }
        return Part(path: path, ink: ink, detail: detail)
    }

    private static func poly(_ points: [CGFloat], _ a: Int, _ b: Int? = nil, detail: Bool = false) -> Part {
        var path = Path()
        for i in stride(from: 0, to: points.count, by: 2) {
            let point = CGPoint(x: points[i],y: points[i+1])
            if i == 0 { path.move(to: point) } else { path.addLine(to: point) }
        }
        path.closeSubpath()
        var ink = GraphicsContext.Shading.color(color(a))
        if let b {
            let rect = path.boundingRect
            ink = .linearGradient(Gradient(colors: [color(a),color(b)]),startPoint: rect.origin,
                                  endPoint: CGPoint(x: rect.minX,y: rect.maxY))
        }
        return Part(path: path, ink: ink, detail: detail)
    }

    private static let side: [Part] = [
        box(-18, 0, 36, 15, 2.6, 0xFFFFFF, 0xC8D1D0),
        box(-17.65, 0.65, 35.3, 8.1, 1.75, 0x466573, 0x152524),
        poly([-17, 1, -8, 1, -12, 8, -17, 8], 0x3F5960),
        poly([4, 1, 8, 1, 4, 8, 0, 8], 0x344E53),
        box(-14.24, 0.7, 0.48, 8, 0, 0x111C21),
        box(-7.24, 0.7, 0.48, 8, 0, 0x111C21),
        box(-0.24, 0.7, 0.48, 8, 0, 0x111C21),
        box(6.76, 0.7, 0.48, 8, 0, 0x111C21),
        box(13.76, 0.7, 0.48, 8, 0, 0x111C21),
        box(-17.8, 9, 35.6, 4.1, 1, 0x087D69, 0x056357),
        box(-17.4, 13.3, 34.8, 1.35, 0.4, 0xB9BFBD, 0x889594),
        box(-16, 13.7, 32, 0.22, 0, 0xE9EEEB, detail: true),
        box(-8.05, 9.55, 2.9, 2.9, 1.45, 0xE2F5EE),
        box(-7.47, 10.13, 1.74, 1.74, 0.87, 0x087D69, detail: true),
        poly([-7.4, 11.4, -6.6, 10.4, -5.8, 11.4], 0xFFFFFF, detail: true),
        box(-4.4, 11.88, 8.1, 0.25, 0, 0xBBE2D5, detail: true),
        poly([4.5, 11.9, 4.5, 11, 6, 11, 6, 10.2, 7, 9.55, 8, 10.2, 8, 11, 9.5, 11, 9.5, 11.9], 0xD1E9E3, detail: true),
        box(-14.95, 11.2, 6.3, 6.3, 3.15, 0x495052),
        box(-14.65, 11.8, 5.7, 5.7, 2.85, 0x202425),
        box(-13.58, 12.87, 3.56, 3.56, 1.78, 0xF4F5F2, 0x7D888B),
        box(-12.65, 13.8, 1.7, 1.7, 0.85, 0x4B5557),
        box(-12.18, 14.27, 0.76, 0.76, 0.38, 0xCFD6D6, detail: true),
        box(8.65, 11.2, 6.3, 6.3, 3.15, 0x495052),
        box(8.95, 11.8, 5.7, 5.7, 2.85, 0x202425),
        box(10.02, 12.87, 3.56, 3.56, 1.78, 0xF4F5F2, 0x7D888B),
        box(10.95, 13.8, 1.7, 1.7, 0.85, 0x4B5557),
        box(11.42, 14.27, 0.76, 0.76, 0.38, 0xCFD6D6, detail: true),
        // 车尾用竖向红灯，车头用斜风挡、外伸后视镜和暖色前灯，缩小时也保留。
        box(-18.8, 8.2, 2.8, 5.35, 1.05, 0x952934),
        box(-18.65, 8.3, 2.2, 3.9, 0.9, 0xFF6950, 0xE32325),
        box(-18.4, 11.95, 1.85, 0.7, 0.25, 0xFFC49A),
        box(-17.1, 1.05, 3.2, 0.96, 0.42, 0xFF5845),
        poly([10.1, 0.35, 16, 0.35, 18.3, 4.3, 19.8, 9.1, 19.8, 12.6, 18.4, 14.3, 15, 14.3, 15, 9.1, 10.1, 9.1], 0xFAFCF9, 0xCFDCDC),
        poly([11, 0.9, 15.55, 0.9, 18.9, 8.6, 11, 8.6], 0x16323E),
        poly([11.85, 1.6, 15.2, 1.6, 17.8, 7.8, 11.85, 7.8], 0x70C4D3, 0x274654),
        poly([11.9, 1.65, 14.6, 1.65, 12.5, 7.75, 11.9, 7.75], 0xA0D8DA),
        box(16.3, 5.7, 4.65, 0.85, 0.4, 0x1C2B30),
        box(19.4, 3.25, 1.95, 3.8, 0.85, 0x354B50, 0x10272F),
        box(15.6, 10, 4.9, 2.45, 1.05, 0xD38828),
        box(16.05, 10.2, 4.3, 1.65, 0.74, 0xFFF5A6),
        box(17, 10.4, 3, 0.78, 0.32, 0xFFFFFF)
    ]

    private static let nose: [Part] = [
        box(-7.6, 0, 15.2, 15, 3.1, 0xFFFFFF, 0xC8D1D0),
        box(-7.15, 0.65, 14.3, 8.3, 2.25, 0x466573, 0x152524),
        poly([-6, 1.7, 1, 1.7, -3.3, 8, -6, 8], 0x39525B),
        box(-6.45, 0.9, 12.9, 2.1, 0.98, 0x111C20),
        box(-4.6, 1.4, 9.4, 0.92, 0.3, 0x268798),
        box(-4.3, 1.65, 8.8, 0.42, 0.2, 0x52E4E8),
        box(-6.4, 8, 12.8, 0.45, 0.2, 0x0E1A1C, detail: true),
        box(-0.58, 9.17, 1.16, 1.16, 0.58, 0x26619A),
        box(-1, 10.7, 2, 1, 0.42, 0x202425),
        box(-1.8, 12.93, 3.6, 1.42, 0.2, 0x52857B),
        poly([-6.85, 9.5, -6.85, 12.2, -4, 12.1, -3.4, 11.25, -3.8, 10.7], 0x172326),
        box(-6.32, 10.18, 1.74, 1.74, 0.87, 0xFCF6DD),
        box(-5.86, 10.64, 0.82, 0.82, 0.41, 0xB4C3C4, detail: true),
        box(-8.85, 5.8, 2.2, 0.38, 0.14, 0x192325),
        box(-9.45, 3, 1.3, 3.2, 0.65, 0x273338, 0x11191B),
        poly([6.85, 9.5, 6.85, 12.2, 4, 12.1, 3.4, 11.25, 3.8, 10.7], 0x172326),
        box(4.58, 10.18, 1.74, 1.74, 0.87, 0xFCF6DD),
        box(5.04, 10.64, 0.82, 0.82, 0.41, 0xB4C3C4, detail: true),
        box(6.65, 5.8, 2.2, 0.38, 0.14, 0x192325),
        box(8.15, 3, 1.3, 3.2, 0.65, 0x273338, 0x11191B)
    ]

    private static let rear: [Part] = [
        box(-7.6, 0, 15.2, 15, 2.8, 0xFFFFFF, 0xC8D1D0),
        box(-7, 0.7, 14, 7.7, 2.1, 0x526B70, 0x152524),
        box(-2, 0.95, 4, 0.55, 0.25, 0xEE533B),
        box(-7.3, 8.8, 14.6, 3.3, 0.2, 0x098B76, 0x076954),
        box(-1.8, 12.8, 3.6, 1.4, 0.2, 0x52857B),
        box(-7.02, 9.3, 1.44, 4, 0.6, 0x982D23),
        box(-6.85, 9.55, 1.1, 1.8, 0.4, 0xFF5845),
        box(5.58, 9.3, 1.44, 4, 0.6, 0x982D23),
        box(5.75, 9.55, 1.1, 1.8, 0.4, 0xFF5845)
    ]

    private static let roof: [Part] = [
        box(-18, -7.6, 36, 15.2, 4.5, 0xC3D0D1, 0xA9B9BC),
        box(-17.6, -7.24, 35.2, 14.48, 4.25, 0xFFFFFF, 0xF4F5F2),
        box(-16.8, -6.24, 33.6, 12.48, 3.8, 0xF4F5F2, 0xFFFFFF),
        box(-13.5, -6, 27, 0.5, 0.25, 0xE2E8E7, detail: true),
        box(-13.5, 5.5, 27, 0.5, 0.25, 0xCEDBDB, detail: true)
    ]

    private static let unit: [Part] = [
        box(-3.85, -4.7, 7.7, 9.4, 2.2, 0xB6BBB3),
        box(-3.8, -4.6, 7.6, 9.2, 2.1, 0xFCF8E8, 0xE8E3CD),
        box(-2.55, -2.55, 5.1, 5.1, 2.55, 0xC8C8B9),
        box(-1.98, -1.98, 3.96, 3.96, 1.98, 0xE5E2CE),
        box(-1.35, -1.15, 2.7, 0.3, 0.12, 0x9FA79F, detail: true),
        box(-1.35, -0.15, 2.7, 0.3, 0.12, 0x9FA79F, detail: true),
        box(-1.35, 0.85, 2.7, 0.3, 0.12, 0x9FA79F, detail: true)
    ]

    private static let shadow: [Part] = [0,1,2].map { index in
        let inset = CGFloat(index)
        let rect = CGRect(x: -19,y: -8.6,width: 38,height: 17.2).insetBy(dx: inset,dy: inset)
        return Part(path: Path(roundedRect: rect,cornerRadius: 6-inset),
                    ink: .color(color(0x202B32).opacity(0.06+0.045*Double(index))),detail: false)
    }
    // 车顶与底盘之间用同一圆角截面过渡，斜向看也不会露出两个平面之间的缝。
    private static let bumper = [box(-17.5,-7.25,35,14.5,4.4,0x97A6A6)]
    private static let shell = [box(-18,-7.6,36,15.2,4.5,0xF4F5F2,0xBCCBCD)]
    private static let window = [box(-17.9,-7.5,35.8,15,4.4,0x253B40,0x182729)]

    static func draw(_ context: GraphicsContext, at center: CGPoint, bus: Shuttle, angle: Double, zoom: CGFloat, selected: Bool, orbit: ShuttleOrbit? = nil, size: CGSize = .zero) {
        var base = context
        base.translateBy(x: center.x,y: center.y)
        let tilt = orbit?.tilt ?? 0.6
        let height: CGFloat = orbit == nil ? 1 : sqrt(1-tilt*tilt)/0.8
        let scale = orbit == nil ? 1 + min(1,max(0,(zoom-1)/3))*0.21
            : min(size.width/46,size.height/(24*height+42*tilt))
        base.scaleBy(x: scale,y: scale)
        // 补偿俯视时的纵向压缩，保证车身纵轴与路线切线一致。
        let yaw = orbit?.yaw ?? atan2(sin(angle),cos(angle)*0.6)
        let c = CGFloat(cos(yaw)), s = CGFloat(sin(yaw))
        let u = CGPoint(x: c,y: tilt*s), v = CGPoint(x: -1.08*s,y: 1.08*tilt*c)
        let down = CGPoint(x: 0,y: height)
        func top(_ axis: CGPoint, _ amount: CGFloat, lift: CGFloat = 0) -> CGPoint {
            CGPoint(x: axis.x*amount,y: axis.y*amount-(7.5+lift)*height)
        }
        func face(_ parts: [Part], _ p: CGPoint, _ x: CGPoint, _ y: CGPoint, _ dark: CGFloat = 0, school: Bool = false) {
            var layer = base
            layer.concatenate(CGAffineTransform(a: x.x,b: x.y,c: y.x,d: y.y,tx: p.x,ty: p.y))
            if (bus.parked || bus.waiting) { layer.addFilter(.saturation(0.48)) }
            for part in parts where !part.detail || zoom >= 1.5 { layer.fill(part.path,with: part.ink) }
            if school && zoom >= 1.5 && abs(c) > 0.25 {
                var name = layer
                name.translateBy(x: -0.4,y: 11)
                name.scaleBy(x: c > 0 ? 0.1 : -0.1,y: 0.1)
                name.draw(Text("湖南农业大学").font(.system(size: 14.8)).foregroundColor(.white),at: .zero)
            }
            if dark > 0 { layer.fill(parts[0].path,with: .color(color(0x152524).opacity(Double(dark)))) }
        }
        if selected {
            base.stroke(Path(ellipseIn: CGRect(x: -22,y: -22,width: 44,height: 44)),
                        with: .color(color(0x15C788).opacity(0.39)),lineWidth: 3)
        }
        face(shadow,CGPoint(x: 0.8,y: 9.7*height),u,v)
        face(bumper,top(u,0,lift: -15),u,v)
        for i in (1...14).reversed() {
            face((2...8).contains(i) ? window : shell,top(u,0,lift: -CGFloat(i)),u,v)
        }
        let sideSign: CGFloat = c > 0 ? 1 : -1
        let endSign: CGFloat = s > 0 ? 1 : -1
        if abs(c) > 0.001 {
            let x = CGPoint(x: u.x*0.88,y: u.y*0.88)
            face(side,top(v,7.6*sideSign),x,down,0.09*(1-s*sideSign),school: true)
        }
        if abs(s) > 0.001 {
            let x = CGPoint(x: v.x*0.88,y: v.y*0.88)
            face(s > 0 ? nose : rear,top(u,18*endSign),x,down,0.07*(1+c*endSign))
        }
        face(roof,top(u,0),u,v)
        for distance: CGFloat in [-10.6,10.6] {
            face(unit,top(u,distance),u,v,0.28)
            face(unit,top(u,distance,lift: 1.25),u,v)
        }
        // 车号嵌在两台空调中间，保持正向。
        let label = String(bus.id)
        let fontSize = min(7.25,15.0/CGFloat(label.count))
        let width = max(8.2,min(11.5,CGFloat(label.count)*4.4+2.3))
        let panel = CGRect(x: -width/2,y: -7.5*height-3.94,width: width,height: 7.88)
        let red = (bus.parked || bus.waiting) ? 0xB55C52 : 0xD94636
        base.fill(Path(roundedRect: panel.insetBy(dx: -0.38,dy: -0.38),cornerRadius: 3.5),
                  with: .color(color(0xFDFBF6)))
        base.fill(Path(roundedRect: panel,cornerRadius: 3.5),
                  with: .color(color(bus.direction == 0 ? 0x68747A : red)))
        base.draw(Text(label).font(.system(size: fontSize,weight: .bold)).foregroundColor(.white),at: CGPoint(x: 0,y: -7.5*height))
    }
}
