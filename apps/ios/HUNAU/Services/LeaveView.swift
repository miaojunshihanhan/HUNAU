import SwiftUI
import UniformTypeIdentifiers
import UIKit
import Photos
import Foundation
import CoreGraphics

struct LeaveView: View {
    private let api: LeaveAPI
    @StateObject private var action = ServiceAction()
    @State private var rows = [LeaveRecord]()
    @State private var loaded = false
    @State private var folder = 0
    @State private var selected: LeaveRecord?
    @State private var draft: LeaveDraft?
    @State private var showing = false
    @State private var confirming = false
    @State private var export: ReportExport?

    init(client: ServiceClient) { api = LeaveAPI(client: client) }

    private var visible: [LeaveRecord] {
        switch folder {
        case 1: return rows.filter { $0.canEdit || $0.stage == "8" }
        case 2: return rows.filter { !$0.returned && $0.stage == "9" }
        default: return rows
        }
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                CampusHeader(title: "请假申请")
                CampusRecordTabs(folders: ["全部","待处理","已审核"], selected: $folder)
                ServiceFeedback(action: action)
                if visible.isEmpty && loaded {
                    Text(["暂无请假记录","暂无待处理的申请","暂无已审核的申请"][folder])
                        .foregroundStyle(HUNAUColors.onSurfaceVariant).padding(28)
                }
                ForEach(Array(visible.enumerated()), id: \.offset) { _, row in
                    Button {
                        action.run {
                            selected = try await api.detail(row)
                            showing = true
                        }
                    } label: {
                        ServiceSection(title: row.type) {
                            Text(row.status).foregroundStyle(row.rejected ? Color.red : HUNAUColors.primary)
                            Text(row.reason.or("请假申请"))
                            Text("\(row.start) 至 \(row.end)").font(.footnote)
                            if !row.length.isEmpty { Text(row.length) }
                        }
                    }.buttonStyle(.plain)
                }
            }.padding(16).disabled(action.busy)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            ServiceTopBar {
                RecordActions(refreshLabel: "刷新请假记录", refresh: { refresh() },
                              createLabel: "新建申请", create: { edit(nil) }, busy: action.busy)
            }.padding(.horizontal, 16)
        }
        .task { if !loaded { refresh() } }
        .sheet(isPresented: $showing, onDismiss: { draft = nil; selected = nil }) {
            let title = draft == nil ? "请假详情" : (selected == nil ? "新建请假申请" : "修改请假申请")
            let editingRecord = draft != nil && selected != nil
            CampusDetailSheet(title: title, closeTitle: editingRecord ? "返回" : "关闭", onClose: {
                if editingRecord { draft = nil }
                else { showing = false }
                action.failure = ""
            }, closeDisabled: action.busy) {
                List {
                    if let binding = Binding($draft) {
                        LeaveEditor(draft: binding, action: action, calculate: calculate)
                        CampusActionButton(label: draft?.original == nil ? "提交申请" : "重新提交",
                                           action: { confirming = true }, enabled: draft?.valid == true)
                    } else if let row = selected {
                        detail(row)
                    }
                    if action.busy || !action.failure.isEmpty || !action.message.isEmpty {
                        ServiceFeedback(action: action)
                    }
                }
                .disabled(action.busy)
                .alert(draft == nil ? "确认撤销请假申请？" : "确认提交请假申请？", isPresented: $confirming) {
                    Button("取消", role: .cancel) {}
                    Button("确认", action: commit)
                } message: { Text(summary) }
                .sheet(item: $export) { file in
                    ReportShare(url: file.url).onDisappear { try? FileManager.default.removeItem(at: file.url) }
                }
            }
        }
    }

    private var summary: String {
        if let draft {
            let type = draft.types.first { $0.id == draft.type }?.label ?? ""
            return "\(type)\n\(draft.start) 至 \(draft.end)\n\(draft.reason)\n\(draft.file?.name ?? "")"
        }
        guard let row = selected else { return "" }
        return "\(row.type)\n\(row.start) 至 \(row.end)\n\(row.reason)"
    }

    @ViewBuilder private func detail(_ row: LeaveRecord) -> some View {
        Section(row.type) {
            LabeledContent("状态", value: row.status)
            Text(row.reason.or("请假申请"))
            LabeledContent("目的地", value: row.value("MDDMC","MDD","LXMDD").or("—"))
            LabeledContent("证明附件", value: row.value("HAS_FILE") == "1" ? "已上传" : "无")
            LabeledContent("开始时间", value: row.start)
            LabeledContent("结束时间", value: row.end)
            LabeledContent("请假时长", value: row.length)
        }
        if row.canEdit { Button("修改申请") { edit(row) } }
        if row.canCancel { Button("撤销申请", role: .destructive) { confirming = true } }
        if row.report != nil {
            Button("下载请假条") {
                action.run {
                    let (data, ext) = try await api.report(row)
                    let url = FileManager.default.temporaryDirectory.appendingPathComponent("请假条_\(UUID().uuidString).\(ext)")
                    try data.write(to: url, options: [.atomic, .completeFileProtection])
                    export = ReportExport(url: url)
                }
            }
            Button("保存请假条图片") {
                action.run {
                    let (data, ext) = try await api.report(row)
                    try await ReportExport.saveImages(data, ext: ext)
                    action.message = "请假条图片已保存，请前往相册查看"
                }
            }
        }
    }

    private func refresh() { action.run { rows = try await api.list(); loaded = true } }
    private func edit(_ row: LeaveRecord?) {
        action.run {
            draft = try await api.draft(row)
            showing = true
            try await updateLength()
        }
    }
    private func calculate() { action.run { try await updateLength() } }
    private func updateLength() async throws {
        draft?.length = nil
        guard let f = draft, !f.start.isEmpty, f.end > f.start else { return }
        let length = try await api.calculate(f.start, f.end)
        if draft?.start == f.start && draft?.end == f.end { draft?.length = length }
    }
    private func commit() {
        let form = draft
        let record = selected
        action.run {
            do {
                try await api.write(form, cancel: record)
                action.message = form == nil ? "请假申请已删除" : (record == nil ? "申请已提交" : "申请已重新提交")
            } catch let rejection as ServiceMessage { throw rejection }
            catch { action.message = "操作结果未确认，请先核对申请记录，避免重复操作" }
            showing = false
            rows = try await api.list()
            loaded = true
        }
    }
}

private struct LeaveEditor: View {
    @Binding var draft: LeaveDraft
    @ObservedObject var action: ServiceAction
    let calculate: () -> Void
    @State private var picking = false

    var body: some View {
        Section("请假信息") {
            choices("请假类型 *", draft.types, $draft.type)
            ServiceDateButton(title: "开始时间 *", raw: draft.start) {
                draft.start = SchoolDate.text($0)
                calculate()
            }
            ServiceDateButton(title: "结束时间 *", raw: draft.end) {
                draft.end = SchoolDate.text($0)
                calculate()
            }
            if !draft.end.isEmpty && draft.end <= draft.start { Text("结束时间须晚于开始时间").foregroundStyle(.red) }
            if let length = draft.length { Text("请假时长  \(length.label)").foregroundStyle(HUNAUColors.primary) }
            else if !draft.start.isEmpty && draft.end > draft.start { Button("重新计算时长", action: calculate) }
            CampusTextField(text: $draft.reason, label: "请假事由 *", axis: .vertical)
        }
        Section("联系信息") {
            CampusTextField(text: $draft.contact, label: "联系人 *")
            CampusTextField(text: $draft.phone, label: "联系电话 *").keyboardType(.phonePad)
            if !draft.phone.isEmpty && !draft.phone.campusMobile { Text("请输入正确的 11 位手机号").foregroundStyle(.red) }
            CampusTextField(text: $draft.companions, label: "同行人员（选填）")
        }
        Section("离校信息") {
            Toggle("是否离校", isOn: $draft.leaving)
            Toggle("是否回宿舍", isOn: $draft.returnsDorm)
            if draft.leaving {
                Toggle("是否出市", isOn: $draft.outsideCity).onChange(of: draft.outsideCity) { if !$0 { draft.outsideProvince = false } }
                if draft.outsideCity { Toggle("是否出省", isOn: $draft.outsideProvince) }
                if draft.regions.isEmpty { Text("地区列表为空，请返回后重试") }
                ForEach(0...draft.area.count, id: \.self) { index in
                    region(index)
                }
                CampusTextField(text: $draft.destination, label: "详细目的地 *")
                CampusTextField(text: $draft.notes, label: "离校备注（选填）")
            }
        }
        if !draft.spec.extras.isEmpty {
            Section("补充信息") {
                ForEach(draft.spec.extras, id: \.name) { field in
                    let value = Binding(get: { draft.values[field.name] ?? "" }, set: { draft.values[field.name] = $0 })
                    let label = field.label + (field.required ? " *" : "")
                    if field.options.isEmpty { CampusTextField(text: value, label: label) }
                    else { choices(label, field.options, value) }
                }
            }
        }
        Section(draft.spec.fileRequired ? "证明附件 *" : "证明附件（选填）") {
            if !draft.spec.accept.isEmpty { Text("支持格式 \(draft.spec.accept)").font(.caption) }
            if draft.original?.value("HAS_FILE") == "1" && draft.file == nil {
                Text("原申请有附件，请重新选择需要提交的证明材料。")
            }
            Button(draft.file == nil ? "选择附件" : "替换附件") { picking = true }
            if let file = draft.file { Text(file.name); Button("移除附件") { draft.file = nil } }
        }.fileImporter(isPresented: $picking, allowedContentTypes: [.data]) { result in
            action.run {
                let file = try await ServiceFile.load(result.get(), accept: draft.spec.accept)
                draft.file = file
            }
        }
    }
    private func choices(_ title: String, _ list: [LeaveChoice], _ value: Binding<String>) -> some View {
        Picker(title, selection: value) {
            Text("请选择").tag("")
            ForEach(list) { Text($0.label).tag($0.id) }
        }.pickerStyle(.menu)
    }
    @ViewBuilder private func region(_ index: Int) -> some View {
        let list = index == 0 ? draft.regions : draft.area.prefix(index).last?.children ?? []
        if !list.isEmpty {
            let label = index < 3 ? ["省份","城市","区县"][index] : "地区"
            choices(label + " *", list, Binding(get: {
                draft.area.indices.contains(index) ? draft.area[index].id : ""
            }, set: { id in
                var path = Array(draft.area.prefix(index))
                if let chosen = list.first(where: { $0.id == id }) { path.append(chosen) }
                draft.area = path
            }))
        }
    }
}

private struct ReportExport: Identifiable {
    let url: URL
    var id: URL { url }
    static func saveImages(_ data: Data, ext: String) async throws {
        guard ["jpg", "png", "pdf"].contains(ext) else { throw ServiceMessage("请使用下载请假条导出此格式的文件") }
        let access = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard access == .authorized || access == .limited else { throw ServiceMessage("请在系统设置中允许添加照片") }
        if ext != "pdf" {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .photo, data: data, options: nil)
            }
            return
        }
        guard let provider = CGDataProvider(data: data as CFData), let doc = CGPDFDocument(provider), doc.numberOfPages > 0 else {
            throw ServiceMessage("无法读取 PDF 请假条")
        }
        var urls = [URL]()
        defer { for url in urls { try? FileManager.default.removeItem(at: url) } }
        for i in 1...doc.numberOfPages {
            guard let page = doc.page(at: i) else { throw CampusError.invalidResponse }
            let box = page.getBoxRect(.mediaBox)
            guard box.width > 0 && box.height > 0 else { throw CampusError.invalidResponse }
            let scale = 2400 / max(box.width, box.height)
            let size = CGSize(width: box.width * scale, height: box.height * scale)
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let png = UIGraphicsImageRenderer(size: size, format: format).pngData { canvas in
                let ctx = canvas.cgContext
                ctx.setFillColor(UIColor.white.cgColor)
                ctx.fill(CGRect(origin: .zero, size: size))
                ctx.translateBy(x: 0, y: size.height)
                ctx.scaleBy(x: scale, y: -scale)
                ctx.translateBy(x: -box.minX, y: -box.minY)
                ctx.drawPDFPage(page)
            }
            let file = FileManager.default.temporaryDirectory.appendingPathComponent("请假条_\(UUID().uuidString)_\(i).png")
            try png.write(to: file, options: [.atomic, .completeFileProtection])
            urls.append(file)
        }
        let images = urls
        try await PHPhotoLibrary.shared().performChanges {
            for url in images { PHAssetCreationRequest.forAsset().addResource(with: .photo, fileURL: url, options: nil) }
        }
    }
}

private struct ReportShare: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
