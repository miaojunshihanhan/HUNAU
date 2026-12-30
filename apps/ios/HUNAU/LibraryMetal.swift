import SwiftUI
import MetalKit

nonisolated struct LibraryMesh: Sendable {
    let parts:[[Float]]
    init() throws {
        guard let url = Bundle.main.url(forResource:"library",withExtension:"bin") else { throw CampusError.invalidURL }
        let bytes = try Data(contentsOf:url)
        parts = try bytes.withUnsafeBytes { (raw:UnsafeRawBufferPointer) -> [[Float]] in
            var offset = 0
            func word() throws -> Int {
                guard offset+4 <= raw.count else { throw CampusError.invalidResponse }
                defer { offset += 4 }
                return Int(raw.loadUnaligned(fromByteOffset:offset,as:UInt32.self))
            }
            guard try word() == 0x314e5548,try word() == 12 else { throw CampusError.invalidResponse }
            return try (0..<12).map { _ in
                let count = try word()
                guard count > 0,count%3 == 0,offset+count*40 <= raw.count else { throw CampusError.invalidResponse }
                defer { offset += count*40 }
                return (0..<(count*10)).map { raw.loadUnaligned(fromByteOffset:offset+$0*4,as:Float.self) }
            }
        }
    }
}

nonisolated struct LibraryCamera: Sendable {
    var yaw:CGFloat = -0.31
    var pitch:CGFloat = 0.37
    var zoom:CGFloat = 1
    var pan:CGSize = .zero
    var pivot:CGPoint = .zero
    var pivotHeight:CGFloat = 0
}
nonisolated struct LibraryFrame: Sendable {
    let grid:LibraryGrid?
    let camera:LibraryCamera
    let size:CGSize
    let corridor:Bool
    let flat:Bool
    let level:Float
    var unit:CGFloat {
        if let grid { return camera.zoom*min(size.width,size.height)/(hypot(CGFloat(grid.cols),CGFloat(grid.rows))+2) }
        return camera.zoom*min(size.width/162,size.height/135*1.28)
    }
    // 房间的旋转中心保存在模型空间。镜头、座位标注、命中检测共用同一份投影偏移。
    var shift:CGSize {
        guard grid != nil else { return camera.pan }
        let p = camera.pivot
        let c = cos(camera.yaw),s = sin(camera.yaw)
        let x = c*p.x+s*p.y
        let y = sin(camera.pitch)*(c*p.y-s*p.x)-cos(camera.pitch)*camera.pivotHeight
        return CGSize(width:-x*unit,height:-y*unit)
    }
    var origin:CGPoint {
        let delta = shift
        return CGPoint(x:size.width/2+delta.width,y:size.height/2+delta.height)
    }
    func focused(_ cell:LibraryCell,zoom:CGFloat) -> LibraryCamera {
        var next = camera
        next.zoom = zoom
        next.pivot = offset(cell.x,cell.y)
        next.pivotHeight = 0.48
        return next
    }
    func dragged(_ dx:CGFloat,_ dy:CGFloat) -> LibraryCamera {
        var next = camera
        guard let grid else {
            next.pan.width += dx
            next.pan.height += dy
            return next
        }
        guard unit > 0 else { return next }
        // 把屏幕位移逆投影到焦点所在水平面，手动平移后围绕新焦点旋转。
        let c = cos(camera.yaw),s = sin(camera.yaw)
        let u = dx/unit,v = dy/unit/max(0.01,sin(camera.pitch))
        let x = camera.pivot.x-c*u+s*v
        let z = camera.pivot.y-s*u-c*v
        let px = min(CGFloat(grid.cols-1)/2,max(-CGFloat(grid.cols+1)/2,x))
        let bend = corridor ? px*px*0.06/CGFloat(grid.cols) : 0
        let pz = min(bend+CGFloat(grid.rows-1)/2,max(bend-CGFloat(grid.rows+1)/2,z))
        next.pivot = CGPoint(x:px,y:pz)
        return next
    }
    func offset(_ x:Int,_ y:Int) -> CGPoint {
        guard let grid else { return .zero }
        let a = CGFloat(x)-CGFloat(grid.cols+1)/2
        let b = CGFloat(y)-CGFloat(grid.rows+1)/2
        return CGPoint(x:a,y:b+(corridor ? a*a*0.06/CGFloat(grid.cols) : 0))
    }
    func project(_ a:CGFloat,_ h:CGFloat,_ b:CGFloat) -> CGPoint {
        let c = cos(camera.yaw),s = sin(camera.yaw)
        let x = c*a+s*b
        let y = sin(camera.pitch)*(c*b-s*a)-cos(camera.pitch)*h
        return CGPoint(x:origin.x+x*unit,y:origin.y+y*unit)
    }
    func seat(_ cell:LibraryCell,_ h:CGFloat = 0.48,_ d:CGFloat = 0) -> CGPoint {
        let p = offset(cell.x,cell.y)
        return project(p.x,h,p.y+d)
    }
    func hit(_ point:CGPoint) -> LibraryCell? {
        func distance(_ c:LibraryCell) -> CGFloat {
            [seat(c),seat(c,0.25,0.27),seat(c,0.4,-0.2)].map { hypot($0.x-point.x,$0.y-point.y) }.min() ?? .infinity
        }
        guard let c = grid?.seats.min(by:{ distance($0)<distance($1) }),distance(c)<unit*0.54 else { return nil }
        return c
    }
    func groups(simple:Bool = false) -> [[SIMD4<Float>]] {
        var result = Array(repeating:[SIMD4<Float>](),count:12)
        guard let grid,grid.valid else { result[0] = [SIMD4(0,-13,0,0)];return result }
        let bounds = CGRect(origin:.zero,size:size).insetBy(dx:-unit,dy:-unit*2)
        func add(_ k:Int,_ p:CGPoint,_ turn:Float = 0,_ width:Float = 0) {
            guard bounds.contains(project(p.x,0,p.y)) else { return }
            result[k].append(SIMD4(Float(p.x),width,Float(p.y),turn))
        }
        for i in 1...grid.cols { for j in 1...grid.rows { add(1,offset(i,j)) } }
        for cell in grid.cells {
            let name = cell.label
            let index:Int
            if !cell.number.isEmpty { index = simple || flat || unit < 22 ? 2 : 3 }
            else if name.contains("窗") { index = 5 }
            else if name.contains("木门") || (name == "门" && cell.wall != nil) { index = 11 }
            else if name.contains("门") { index = 6 }
            else if name.contains("柱") { index = 7 }
            else if name.contains("绿植") { index = 8 }
            else if name.contains("桌") { index = 9 }
            else if name.contains("墙") { index = 4 }
            else { index = 10 }
            if let wall = cell.wall {
                // 外法线指向相机时整面隐藏，门窗与墙体采用相同的朝向。
                let facing = sin(CGFloat(wall.turn))*sin(camera.yaw)-cos(CGFloat(wall.turn))*cos(camera.yaw)
                if !flat && facing > 0.00001 { continue }
                let x = CGFloat(wall.x)-CGFloat(grid.cols+1)/2
                let y = CGFloat(wall.y)-CGFloat(grid.rows+1)/2
                let bend = corridor ? x*x*0.06/CGFloat(grid.cols) : 0
                add(index,CGPoint(x:x,y:y+bend),wall.turn,wall.width)
            } else {
                let vertical = ((4...6).contains(index) || index == 11) && (cell.x == 1 || cell.x == grid.cols)
                add(index,offset(cell.x,cell.y),vertical ? Float.pi/2 : 0)
            }
        }
        return result
    }
}

// 定点数据以十个连续 Float 储存，避免两端 SIMD3 对齐方式不同。
nonisolated final class LibraryPipeline: @unchecked Sendable {
    let buffers:[MTLBuffer]
    let queue:MTLCommandQueue
    let pipeline:MTLRenderPipelineState
    let depth:MTLDepthStencilState
    init(_ device:MTLDevice,_ mesh:LibraryMesh) throws {
        let source = """
        #include <metal_stdlib>
        using namespace metal;
        struct Output { float4 position [[position]]; float3 rgb; };
        vertex Output building(uint i [[vertex_id]], uint j [[instance_id]],
            const device float *vertices [[buffer(0)]], const device float4 *instances [[buffer(1)]],
            constant float4 *parameters [[buffer(2)]]) {
            const device float *v=vertices+10*i;
            float4 a=parameters[0],view=parameters[1],t=instances[j];
            float c=cos(t.w),s=sin(t.w);
            float localX=v[0]*(t.y>0.f?t.y:1.f);
            float3 p=float3(localX*c+v[2]*s,v[1],v[2]*c-localX*s)+float3(t.x,min(t.y,0.f),t.z);
            float3 n=float3(v[3]*c+v[5]*s,v[4],v[5]*c-v[3]*s);
            float x=p.x*a.x+p.z*a.y,z=p.z*a.x-p.x*a.y;
            Output o;
            o.position=float4(float2(x,p.y*a.z-z*a.w)*view.xy+view.zw,0.5-(z*a.z+p.y*a.w)/1600.,1.);
            o.rgb=float3(v[6],v[7],v[8])*(0.83+dot(n,float3(-0.14,0.16,0.08)));
            if(v[9]==1.)o.rgb+=0.05*a.z;
            float level=parameters[2].x;
            if(level>0 && abs(v[1]-(level*6.-3.))<2.8)o.rgb=mix(o.rgb,float3(.35,.92,.65),.45f);
            return o;
        }
        fragment float4 shade(Output o [[stage_in]]) { return float4(o.rgb,1); }
        """
        let lib = try device.makeLibrary(source:source,options:nil)
        let descriptor = MTLRenderPipelineDescriptor()
        descriptor.vertexFunction = lib.makeFunction(name:"building")
        descriptor.fragmentFunction = lib.makeFunction(name:"shade")
        descriptor.colorAttachments[0].pixelFormat = .bgra8Unorm
        descriptor.depthAttachmentPixelFormat = .depth32Float
        pipeline = try device.makeRenderPipelineState(descriptor:descriptor)
        let settings = MTLDepthStencilDescriptor()
        settings.depthCompareFunction = .less
        settings.isDepthWriteEnabled = true
        guard let q = device.makeCommandQueue(),let d = device.makeDepthStencilState(descriptor:settings)
        else { throw CampusError.invalidResponse }
        queue = q; depth = d
        buffers = try mesh.parts.map { part in
            guard let buffer = device.makeBuffer(bytes:part,length:part.count*4,options:.storageModeShared)
            else { throw CampusError.invalidResponse }
            return buffer
        }
    }
    func encode(_ frame:LibraryFrame,_ pass:MTLRenderPassDescriptor,_ drawable:CAMetalDrawable,
                completion:@escaping @Sendable (Bool)->Void) {
        guard let cmd = queue.makeCommandBuffer(),let encoder = cmd.makeRenderCommandEncoder(descriptor:pass)
        else { completion(false);return }
        encoder.setRenderPipelineState(pipeline)
        encoder.setDepthStencilState(depth)
        let a = frame.camera
        let w = frame.size.width,h = frame.size.height,shift = frame.shift
        let params:[SIMD4<Float>] = [
            SIMD4(Float(cos(a.yaw)),Float(sin(a.yaw)),Float(cos(a.pitch)),Float(sin(a.pitch))),
            SIMD4(Float(2*frame.unit/w),Float(2*frame.unit/h),Float(2*shift.width/w),Float(-2*shift.height/h)),
            SIMD4(frame.grid == nil ? frame.level : 0,0,0,0)]
        encoder.setVertexBytes(params,length:48,index:2)
        for (i,list) in frame.groups().enumerated() where !list.isEmpty {
            guard let instances = queue.device.makeBuffer(bytes:list,length:16*list.count,options:.storageModeShared)
            else { encoder.endEncoding();completion(false);return }
            encoder.setVertexBuffer(buffers[i],offset:0,index:0)
            encoder.setVertexBuffer(instances,offset:0,index:1)
            encoder.drawPrimitives(type:.triangle,vertexStart:0,vertexCount:buffers[i].length/40,instanceCount:list.count)
        }
        encoder.endEncoding()
        cmd.addCompletedHandler { completion($0.status == .completed) }
        cmd.present(drawable)
        cmd.commit()
    }
}

private final class LibrarySurface:MTKView {
    var renderer:LibraryPipeline?
    var frameData:LibraryFrame?
    var report:((Bool)->Void)?
    private let work = DispatchQueue(label:"hunau.library.metal",qos:.userInteractive)
    override func draw(_ rect:CGRect) {
        guard let renderer,let f = frameData,f.size.width>0,f.size.height>0,
              let pass = currentRenderPassDescriptor,let drawable = currentDrawable else { return }
        work.async { [weak self] in
            renderer.encode(f,pass,drawable) { [weak self] success in
                DispatchQueue.main.async { [weak self] in self?.report?(success) }
            }
        }
    }
}

struct LibraryMetal: UIViewRepresentable {
    let pipeline:LibraryPipeline
    let frameData:LibraryFrame
    let report:(Bool)->Void
    func makeUIView(context:Context) -> MTKView {
        let view = LibrarySurface(frame:.zero,device:pipeline.queue.device)
        view.colorPixelFormat = .bgra8Unorm
        view.depthStencilPixelFormat = .depth32Float
        view.clearColor = MTLClearColorMake(0,0,0,0)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.isPaused = true
        view.enableSetNeedsDisplay = true
        return view
    }
    func updateUIView(_ view:MTKView,context:Context) {
        guard let surface = view as? LibrarySurface else { return }
        surface.renderer = pipeline
        surface.frameData = frameData
        surface.report = report
        surface.setNeedsDisplay()
    }
}
