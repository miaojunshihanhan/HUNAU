import Foundation
import SwiftSoup

nonisolated struct LeaveChoice: Identifiable, Sendable {
    let id: String
    let label: String
    var children: [Self] = []

    static func parse(_ rows: [CampusJSON]) -> [Self] {
        rows.map {
            Self(id: $0.field("id"), label: $0.field("text","name"), children: parse($0["children"] as? [CampusJSON] ?? []))
        }.filter { !$0.id.isEmpty && !$0.label.isEmpty }
    }
    func path(_ target: String) -> [Self]? {
        if id == target { return [self] }
        for child in children {
            if let rest = child.path(target) { return [self] + rest }
        }
        return nil
    }
}

nonisolated struct LeaveSpec: Sendable {
    nonisolated struct Extra: Sendable {
        let name, label, initial: String
        let required: Bool
        let options: [LeaveChoice]
    }
    var hidden = [String:String]()
    var extras = [Extra]()
    var fileRequired = false
    var accept = ""

    static func parse(_ html: String) throws -> Self {
        let doc = try SwiftSoup.parse(html)
        let forms = try doc.select("form").array()
        guard let form = try forms.first(where: { try !$0.select("[name=qjsy],[name=qjyy]").isEmpty() }) ?? doc.body()
        else { throw CampusError.invalidResponse }
        var result = Self()
        if let file = try form.select("input[type=file][name=pathFile]").first() {
            result.fileRequired = file.hasAttr("required")
            result.accept = try file.attr("accept")
        }
        let managed: Set<String> = ["", "operationType","id","qjlxM.dm","qjlx","lx","qjlb","qjsy","qjyy","kssj","jssj",
            "ts","jsTs","hour","jsHour","lxr","lxrdh","txry","lxInd","mdd","lxqx.dm","lxMdd","huisusheInd",
            "lxBz","chushiInd","chushengInd","pathFile","pathFile_upload_file_hid_input"]
        let controls = try form.select("input[name],textarea[name],select[name]").array().filter { !$0.hasAttr("disabled") }
        let labels = try form.select("label[for]").array()
        var seen = managed
        for field in controls {
            let name = try field.attr("name")
            guard seen.insert(name).inserted else { continue }
            let type = try field.attr("type")
            if type == "hidden" {
                if form.tagName() == "form" { result.hidden[name] = try field.val() }
                continue
            }
            if ["file","password","submit","button","reset"].contains(type) || field.hasAttr("readonly") { continue }
            let linked = try labels.first { try $0.attr("for") == field.id() && !field.id().isEmpty }
            let label = try linked?.text() ?? field.attr("placeholder").or(field.attr("title"))
            let required = field.hasAttr("required") || label.contains("*")
            if label.isEmpty && !required && form.tagName() != "form" { continue }
            let options: [LeaveChoice]
            let initial: String
            if type == "radio" || type == "checkbox" {
                let group = try controls.filter { try $0.attr("name") == name }
                options = try group.map { control in
                    let value = try control.val()
                    let parent = control.parents().array().first { $0.tagName() == "label" }
                    return LeaveChoice(id: value, label: try parent?.text() ?? value)
                }
                initial = try group.first { $0.hasAttr("checked") }?.val() ?? ""
            } else {
                options = try field.select("option[value]").array().map {
                    LeaveChoice(id: try $0.val(), label: try $0.text())
                }.filter { !$0.id.isEmpty }
                initial = try field.select("option[selected]").first()?.val() ?? field.val()
            }
            result.extras.append(Extra(name: name, label: label.or(name), initial: initial, required: required, options: options))
        }
        return result
    }
}

nonisolated struct LeaveRecord: Identifiable, Sendable {
    let fields: [String:String]
    func value(_ names: String...) -> String {
        names.compactMap { fields[$0]?.serviceTrim }.first { !$0.isEmpty } ?? ""
    }
    var id: String { value("ID") }
    var type: String { value("LXMC").or("请假申请") }
    var start: String { value("KSSJ") }
    var end: String { value("JSSJ") }
    var reason: String { value("QJSY","QJYY") }
    var stage: String { value("SHZT") }
    var stageName: String { value("SHZTMC") }
    var result: String { value("SHJGMC") }
    var returned: Bool { stageName.contains("退回") || result.contains("退回") }
    var rejected: Bool {
        returned || ["未通过","不通过","驳回","拒绝","不同意","未获通过"].contains { stageName.contains($0) || result.contains($0) }
    }
    var approved: Bool {
        if rejected || ["0","8"].contains(stage) || ["待审核","审核中"].contains(stageName) { return false }
        if !result.isEmpty { return ["通过","已通过","审核通过","审批通过"].contains(result) }
        if ["已通过","审核通过","已审核·已通过","已审核·通过"].contains(stageName) { return true }
        return (stage == "9" || stageName == "已审核") && value("SHJG") == "1"
    }
    var canCancel: Bool {
        !id.isEmpty && !rejected && (stage == "0" || (stage.isEmpty && stageName == "待审核")) &&
            (stageName.isEmpty || stageName == "待审核")
    }
    var canEdit: Bool { canCancel || (returned && !id.isEmpty) }
    var status: String {
        if approved { return "已审核·" + result.or("已通过") }
        if !rejected && stage == "0" { return "待审核" }
        if !rejected && stage == "8" { return "审核中" }
        let label = stageName.or(rejected || stage == "9" ? "已审核" : "状态未知")
        return result.isEmpty || label == result ? label : label + "·" + result
    }
    var length: String {
        LeaveDuration(days: Int(value("TS")) ?? 0, hours: Int(value("HOUR")) ?? 0).label
    }
    var report: URL? {
        guard approved && !id.isEmpty else { return nil }
        return URL(string: LeaveAPI.root + "content/student/leave/stu/apply/myreport?dm=" + id.queryValue)
    }

    static func parse(_ data: CampusJSON, original: Self? = nil) throws -> Self {
        var fields = original?.fields ?? [:]
        for (key, raw) in data where !(raw is NSNull) {
            let code = key.uppercased()
            if let node = raw as? CampusJSON {
                let status = ["SHZT","SHJG"].contains(code)
                let dm = node.field("dm")
                if !dm.isEmpty { fields[code + (status ? "" : ".DM")] = dm }
                if status && !node.field("mc").isEmpty { fields[code + "MC"] = node.field("mc") }
            } else if !data.field(key).isEmpty { fields[code] = data.field(key) }
        }
        let row = Self(fields: fields)
        if let original, original.id != row.id { throw CampusError.invalidResponse }
        return row
    }
}

nonisolated struct LeaveDuration: Sendable {
    let days, hours: Int
    var label: String { (days > 0 ? "\(days)天" : "") + (hours > 0 ? "\(hours)小时" : "") }
}

nonisolated struct LeaveDraft: Sendable {
    let types, regions: [LeaveChoice]
    let spec: LeaveSpec
    let original: LeaveRecord?
    var type = "", start = "", end = "", reason = "", contact = "", phone = "", companions = ""
    var destination = "", notes = ""
    var leaving = false, returnsDorm = true, outsideCity = false, outsideProvince = false
    var area = [LeaveChoice]()
    var values = [String:String]()
    var length: LeaveDuration?
    var file: ServiceFile?

    init(types: [LeaveChoice], regions: [LeaveChoice], spec: LeaveSpec, original: LeaveRecord? = nil) {
        self.types = types
        self.regions = regions
        self.spec = spec
        self.original = original
        for extra in spec.extras { values[extra.name] = original?.fields[extra.name.uppercased()] ?? extra.initial }
        guard let r = original else { return }
        let matching = types.filter { $0.label == r.type }
        type = types.first { $0.id == r.value("QJLXM.DM","QJLX","LX") }?.id ?? (matching.count == 1 ? matching[0].id : "")
        start = SchoolDate.parse(String(r.start.prefix(16))).map { SchoolDate.text($0) } ?? ""
        end = SchoolDate.parse(String(r.end.prefix(16))).map { SchoolDate.text($0) } ?? ""
        reason = r.reason
        contact = r.value("LXR")
        phone = r.value("LXRDH")
        companions = r.value("TXRY")
        destination = r.value("LXMDD","LX_MDD","MDD")
        notes = r.value("LXBZ","LX_BZ")
        area = regions.lazy.compactMap { $0.path(r.value("LXQX.DM","LXQX","LX_QX")) }.first ?? []
        leaving = r.value("LXIND","LX_IND") == "1" || !destination.isEmpty || !area.isEmpty
        returnsDorm = r.value("HUISUSHEIND","HUISUSHE_IND") != "0"
        outsideProvince = r.value("CHUSHENGIND","CHUSHENG_IND") == "1"
        outsideCity = outsideProvince || r.value("CHUSHIIND","CHUSHI_IND") == "1"
    }

    var valid: Bool {
        types.contains { $0.id == type } && !type.serviceTrim.isEmpty && !contact.serviceTrim.isEmpty && phone.campusMobile &&
            (!leaving || (area.last?.children.isEmpty == true && !destination.serviceTrim.isEmpty)) &&
            !start.isEmpty && end > start && length != nil && !reason.serviceTrim.isEmpty &&
            (!spec.fileRequired || file != nil) && !spec.extras.contains { $0.required && (values[$0.name] ?? "").serviceTrim.isEmpty }
    }

    func fields() throws -> [String:String] {
        guard valid, let length, original?.canEdit != false else { throw CampusError.invalidResponse }
        func flag(_ value: Bool) -> String { value ? "1" : "0" }
        let managed = [
            "operationType": original == nil ? "Create" : "Update", "id": original?.id ?? "", "qjlxM.dm": type.serviceTrim,
            "kssj": start, "jssj": end, "qjsy": reason.serviceTrim, "ts": String(length.days), "jsTs": String(length.days),
            "hour": String(length.hours), "jsHour": String(length.hours), "lxr": contact.serviceTrim, "lxrdh": phone.serviceTrim,
            "txry": companions.serviceTrim, "lxInd": flag(leaving), "huisusheInd": flag(returnsDorm),
            "lxqx.dm": leaving ? (area.last?.id ?? "") : "", "lxMdd": leaving ? destination.serviceTrim : "",
            "lxBz": leaving ? notes.serviceTrim : "", "chushiInd": flag(leaving && outsideCity),
            "chushengInd": flag(leaving && outsideCity && outsideProvince)
        ]
        return spec.hidden.merging(values) { _, v in v }.merging(managed) { _, v in v }
    }

    func body() throws -> ServiceBody {
        var params = try fields()
        if original != nil && file == nil {
            params["pathFile"] = ""
            return .form(params)
        }
        params["pathFile_upload_file_hid_input"] = file == nil ? "" : "1_1"
        return .multipart(params, key: "pathFile", file: file)
    }
}

nonisolated struct LeaveAPI: Sendable {
    let client: ServiceClient
    static let root = "https://xgxt.hunau.edu.cn/"
    private var page: String { Self.root + "wap/menu/student/leave/qjsq" }
    private let apply = "student/leave/apply_stu"
    private let host = "xgxt.hunau.edu.cn"

    init(client: ServiceClient) { self.client = client }

    func read(_ url: URL, report: Bool = false, referer: String? = nil) async throws -> CampusPage {
        try await client.read {
            let revision = await client.session.studentRevision
            for attempt in 0...1 {
                do {
                    var headers = ["Referer":referer ?? page]
                    if !report { headers["X-Requested-With"] = "XMLHttpRequest"; headers["Accept"] = "*/*" }
                    let data = try await client.request(url, hosts: [host], headers: headers)
                    let head = String(decoding: data.data.prefix(2048), as: UTF8.self).serviceTrim
                    if head.hasPrefix("<") || head.contains("cas/login") || head.contains("统一身份认证") || head.contains("请重新登录") || head.contains("未登录") {
                        throw CampusError.sessionExpired
                    }
                    return data
                } catch CampusError.sessionExpired {
                    guard attempt == 0 else { throw CampusError.sessionExpired }
                    try await client.session.recoverStudent(revision) {
                        let cas = URL(string: "https://\(CampusEndpoint.ssoHost)/cas/login?service=\(Self.root.queryValue)")!
                        let login = try await CampusPageLoader(session: client.session, transport: client.transport).page(start: cas)
                        guard login.url.host == host else { throw CampusError.sessionExpired }
                    }
                }
            }
            throw CampusError.sessionExpired
        }
    }

    func endpoint(_ path: String, _ query: String = "") throws -> URL {
        let tail = query.isEmpty ? "" : query + "&"
        guard let url = URL(string: Self.root + "content/" + path + "?" + tail + "_t_s_=\(SchoolDate.millis)") else {
            throw CampusError.invalidURL
        }
        return url
    }

    func list() async throws -> [LeaveRecord] {
        let query = "bSortable_0=false&bSortable_1=false&iSortingCols=1&iDisplayStart=0&iDisplayLength=50&iSortCol_0=3&sSortDir_0=desc"
        let data = try await read(endpoint("tabledata/" + apply, query)).text().object()
        guard let rows = data["aaData"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        return try rows.map { try LeaveRecord.parse($0) }.sorted { $0.start > $1.start }
    }

    func detail(_ record: LeaveRecord) async throws -> LeaveRecord {
        guard !["",".",".."].contains(record.id) else { throw CampusError.invalidResponse }
        let data = try await read(endpoint(apply + "/" + record.id.queryValue)).text().object()
        return try LeaveRecord.parse(data, original: record)
    }

    func draft(_ row: LeaveRecord?) async throws -> LeaveDraft {
        func choices(_ path: String, _ query: String) async throws -> [LeaveChoice] {
            let data = try await read(endpoint(path, query)).data
            guard let rows = try JSONSerialization.jsonObject(with: data) as? [CampusJSON] else { throw CampusError.invalidResponse }
            return LeaveChoice.parse(rows)
        }
        let types = try await choices("json/selects", "name=MsDict&paramValue=DM_SF_QJLX")
        let regions = try await choices("json/selects/wap/ssx","xian_allow_empty=0")
        guard !types.isEmpty else { throw ServiceMessage("请假选项为空，请重试") }
        let spec = try await client.read {
            let form = try await CampusPageLoader(session: client.session, transport: client.transport).page(start: URL(string: page)!)
            guard form.url.host == host else { throw CampusError.sessionExpired }
            return try LeaveSpec.parse(form.text())
        }
        return LeaveDraft(types: types, regions: regions, spec: spec, original: row)
    }

    func calculate(_ start: String, _ end: String) async throws -> LeaveDuration {
        let query = "kssj=\(start.queryValue)&jssj=\(end.queryValue)"
        let data = try await read(endpoint("student/leave/calculate", query)).text().object()
        let days = Int(data.field("day","days")) ?? 0
        let hours = Int(data.field("hour","hours")) ?? 0
        guard days >= 0, hours >= 0, days > 0 || hours > 0 else { throw ServiceMessage("请假时长无效，请检查时间") }
        return LeaveDuration(days: days, hours: hours)
    }

    func write(_ draft: LeaveDraft?, cancel: LeaveRecord?) async throws {
        let body: ServiceBody
        if let draft { body = try draft.body() }
        else if let cancel, cancel.canCancel { body = .form(["dm":cancel.id]) }
        else { throw ServiceMessage("请刷新核对审核状态") }
        let url = try endpoint(draft == nil ? apply + "/del" : apply)
        let raw = try await client.request(url, hosts: [host], headers: ["Referer":page,"X-Requested-With":"XMLHttpRequest","Accept":"*/*"], body: body).text().serviceTrim
        if draft == nil {
            if raw == "true" { return }
            if raw == "false" { throw ServiceMessage("删除失败，请刷新核对审核状态") }
            throw ServiceMessage(try raw.object().field("msg").or("删除失败，请刷新核对审核状态"))
        }
        let result = try raw.object()
        guard let success = result["result"] as? Bool else { throw CampusError.invalidResponse }
        if !success {
            let reason = (result["errorInfoList"] as? [String])?.first ?? ""
            throw ServiceMessage(reason.or(result.field("msg")).or("提交失败，请检查申请信息"))
        }
    }

    func report(_ row: LeaveRecord) async throws -> (Data, String) {
        guard let url = row.report else { throw CampusError.invalidURL }
        let response = try await read(url, report: true)
        let data = response.data
        if data.starts(with: "%PDF-".utf8) { return (data, "pdf") }
        if data.starts(with: [137,80,78,71,13,10,26,10]) { return (data, "png") }
        if data.starts(with: [255,216,255]) { return (data, "jpg") }
        if data.starts(with: [80,75,3,4]), response.response.mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" {
            return (data, "docx")
        }
        throw ServiceMessage("学工系统未返回可识别的请假条文件，请检查审批状态")
    }
}
