import Foundation
import CoreTransferable
import SwiftUI
import PhotosUI
import AVFoundation
import UniformTypeIdentifiers
import UIKit
import ImageIO

struct RepairImagePicker: View {
    @ObservedObject var model: RepairModel
    let field: RepairField
    @State private var photo: PhotosPickerItem?
    @State private var camera = false
    @State private var picking = false

    var body: some View {
        HStack {
            PhotosPicker(selection:$photo,matching:.images) { Label("相册",systemImage:"photo") }
            Button("拍照") {
                Task {
                    guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
                        model.errorText = "当前设备无法使用相机"
                        return
                    }
                    let status = await CampusSystemPermissions.shared.request(.camera)
                    if status == .authorized { camera = true }
                    else { model.errorText = "请在系统设置中允许相机访问，或从相册选择图片" }
                }
            }
            Button("选择文件") { picking = true }
        }
        .onChange(of:photo) { item in
            guard let item else { return }
            photo = nil
            model.upload(field) {
                guard let data = try await item.loadTransferable(type:Data.self) else { throw ServiceMessage("无法读取图片") }
                return try Self.file(data)
            }
        }
        .fileImporter(isPresented:$picking,allowedContentTypes:[.image]) { result in
            model.upload(field) {
                let uploaded = try await ServiceFile.load(result.get(),accept:"image/*")
                return try Self.file(uploaded.data)
            }
        }
        .fullScreenCover(isPresented:$camera) {
            RepairCamera { image in
                camera = false
                if let image {
                    model.upload(field) {
                        guard let data = image.jpegData(compressionQuality:0.87) else { throw ServiceMessage("无法读取图片") }
                        return try Self.file(data)
                    }
                }
            }.ignoresSafeArea()
        }
    }

    private static func file(_ data: Data) throws -> ServiceFile {
        guard data.count <= 12 * 1024 * 1024 else { throw ServiceMessage("图片超过 12 MB") }
        guard let source = CGImageSourceCreateWithData(data as CFData,nil),
              let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
              type.conforms(to:.image), let mime = type.preferredMIMEType else { throw ServiceMessage("请选择图片") }
        let ext = mime.dropFirst(6).filter { $0.isLetter || $0.isNumber }
        return ServiceFile(name:"repair-\(SchoolDate.millis).\(ext)",mime:mime,data:data)
    }
}

private struct RepairCamera: UIViewControllerRepresentable {
    let finish: (UIImage?) -> Void
    func makeCoordinator() -> Coordinator { Coordinator(finish) }
    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }
    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}
    final class Coordinator: NSObject, UINavigationControllerDelegate, UIImagePickerControllerDelegate {
        let finish: (UIImage?) -> Void
        init(_ finish: @escaping (UIImage?) -> Void) { self.finish = finish }
        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { finish(nil) }
        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey:Any]) {
            finish(info[.originalImage] as? UIImage)
        }
    }
}

struct RepairAttachment: View {
    let api: RepairAPI
    let file: CampusJSON
    var remove: (() -> Void)?
    @State private var preview = false
    @State private var deleting = false
    @State private var image: UIImage?
    @State private var failure = ""
    @State private var scale: CGFloat = 1

    var body: some View {
        let id = file.field("id","file_id")
        let name = file.display("upload_file_name","file_name","display_name","name")
        let sensitive = file.field("_field") == "zjsmj" || !(file.field("_label") + name).captures("证件|身份证|学生证|教工卡|扫描件").isEmpty
        HStack {
            Button { preview = true } label: {
                Label(sensitive ? "证件图片" : name.or("查看附件图片"), systemImage:"photo").lineLimit(2)
            }.disabled(id.isEmpty)
            Spacer()
            if remove != nil { Button("删除",role:.destructive) { deleting = true } }
        }
        .alert("确认删除附件？",isPresented:$deleting) {
            Button("取消",role:.cancel) {}
            Button("删除",role:.destructive) { remove?() }
        }
        .sheet(isPresented:$preview, onDismiss:{ image = nil; scale = 1 }) {
            CampusDetailSheet(title: "附件预览") {
                Group {
                    if let image {
                        ScrollView([.horizontal,.vertical]) {
                            Image(uiImage:image).resizable().scaledToFit()
                                .frame(width: min(image.size.width, 360) * scale)
                                .gesture(MagnificationGesture().onChanged { scale = min(5,max(1,$0)) })
                        }
                    } else if !failure.isEmpty { Text(failure) }
                    else { ProgressView() }
                }
                .task {
                    failure = ""
                    do {
                        let data = try await api.read { try await $0.image(id) }
                        guard let result = UIImage(data:data) else { throw ServiceMessage("附件无法作为图片显示") }
                        image = result
                    } catch { failure = error.localizedDescription }
                }
            }
        }
    }
}

struct RepairDetails: View {
    @ObservedObject var model: RepairModel
    let detail: RepairDetail
    @State private var pending: RepairChoice?
    private var order: RepairOrder { detail.order }
    private var raw: CampusJSON { order.raw }
    private static let link = #"<<[^>]*?/file/download[^>]*?[?&]id=([A-Za-z0-9_.-]+)[^>]*>>"#
    private var attachments: [CampusJSON] {
        var items = detail.files
        for log in detail.logs {
            items += repairRows(log["attachments"])
            for match in log.display("description").captures(Self.link) { items.append(["id":match[1]]) }
        }
        var seen = Set<String>()
        return items.filter { seen.insert($0.field("id","file_id")).inserted }
    }
    var body: some View {
        if detail.incomplete {
            Text("部分工单信息加载失败")
            Button("刷新工单详情") { model.open(order) }
        }
        Section(order.catalog?.title ?? "工单基本信息") {
            Text(order.title).font(.headline)
            info("状态",order.status)
            info("工单编号",raw.display("code").or(order.id))
            info("创建人",raw.display("create_user"))
            info("处理人",raw.display("handler","actual_handler"))
            info("处理部门",raw.display("handler_department","actual_handler_department"))
            info("创建时间",SchoolDate.display(raw.display("create_time")))
            info("受理时间",SchoolDate.display(raw.display("slshj","accept_time")))
            info("关闭时间",SchoolDate.display(raw.display("close_time")))
            info("优先级",raw.display("priority_group"))
        }
        Section("预约时间") {
            info("预约日期",SchoolDate.display(raw.display("yyrq","appointment_date"),day:true).or("暂无预约信息"))
            info("预约时段",raw.display("yywxsj","yysd","appointment_period"))
            info("预约说明",raw.display("yysm","appointment_note"))
        }
        Section("报修人信息") {
            info("报修人",raw.display("apply_user","xm"))
            info("学工号",raw.display("xgh"))
            info("所属部门",raw.display("apply_department"))
            info("联系电话",raw.display("lxfs","phone"))
        }
        Section("报修信息") {
            info("故障分类",raw.display("fault_type","classify"))
            info("具体地点",order.location)
            info("问题描述",order.description)
            info("补充说明",raw.display("bchshm"))
            ForEach(Array(detail.fields.enumerated()),id:\.offset) { _, field in
                if !field.upload && !["xm","xgh","lxfs","wtmsh","bchshm","yywxsj","yyrq","bxdd","classify"].contains(field.id) {
                    let text = raw.display(field.id)
                    info(field.label,field.date ? SchoolDate.display(text) : text)
                }
            }
        }
        Section("维修结果与评价") {
            info("维修人员",raw.display("actual_handler"))
            info("维修部门",raw.display("actual_handler_department"))
            info("处理结果",raw.display("chljg"))
            info("完成时间",SchoolDate.display(raw.display("complete_time")))
            info("评分",raw.display("score").or("暂未评价"))
            info("评价类型",raw.display("评价类型","evaluate_type"))
            info("评价时间",SchoolDate.display(raw.display("evaluate_time","evaluation_time","pjshj")))
            info("评价内容",raw.display("user_response"))
        }
        if !attachments.isEmpty {
            Section("相关附件") {
                ForEach(Array(attachments.enumerated()),id:\.offset) { _, file in
                    RepairAttachment(api:model.api,file:file)
                }
            }
        }
        Section("处理进度") {
            if detail.logs.isEmpty { Text("暂无处理记录") }
            ForEach(Array(detail.logs.enumerated()),id:\.offset) { _, log in
                let description = log.display("description").replacingOccurrences(of:Self.link,with:"",options:.regularExpression)
                    .replacingOccurrences(of:"$$",with:"").serviceTrim
                VStack(alignment:.leading,spacing:4) {
                    Text(log.display("action_name","action","node_name").or("处理记录")).font(.headline)
                    Text(SchoolDate.display(log.display("create_time","modify_time"))).font(.caption)
                    Text(log.display("create_user","modify_user").or("系统") + "  " + log.display("create_department","department"))
                    Text(description)
                }.textSelection(.enabled)
            }
        }
        ForEach(Array(detail.actions.enumerated()),id:\.offset) { _, action in
            let title = action.display("display_name","name")
            Button(title) { pending = RepairChoice(id:action.field("id"),label:title) }
                .buttonStyle(.bordered).frame(maxWidth:.infinity)
        }
        .alert(item:$pending) { action in
            Alert(title:Text("确认对该工单执行「\(action.label)」？"),
                  primaryButton:.default(Text("确认")) { model.act(action.id) },secondaryButton:.cancel(Text("返回")))
        }
    }
    @ViewBuilder private func info(_ label: String, _ value: String) -> some View {
        if !value.isEmpty { LabeledContent(label,value:value).textSelection(.enabled) }
    }
}
