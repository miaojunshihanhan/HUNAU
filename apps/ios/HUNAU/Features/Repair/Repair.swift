import Foundation

nonisolated struct RepairCatalog: Identifiable, Sendable {
    let id, title, subtitle, process: String
    static let all: [RepairCatalog] = [
        RepairCatalog(id: "5bbbaf0a-b7b7-11eb-b305-4bcc6b2984af", title: "后勤报修", subtitle: "宿舍、公共设施与生活服务", process: "4e2cc26d-08b4-4cab-a3a7-fba23a23e11d"),
        RepairCatalog(id: "b4435ca0-99f6-11ec-bf7a-177427586306", title: "校园网络报修", subtitle: "无线网络、网线与校园网故障", process: "d86a31ef-6e54-4da5-8c8f-a881986ec422"),
        RepairCatalog(id: "f11e3e78-9ace-11ec-9f07-f7b2f4ca88d7", title: "一校通报修", subtitle: "一卡通、数字校园与信息化设备", process: "aa21a42a-a2f7-48a7-aae6-fc374e4ebc44"),
        RepairCatalog(id: "ffa62964-9539-11ec-a409-0f7763ad71f7", title: "业务系统报修", subtitle: "教务、门户及其他业务系统", process: "f83a50f6-95f9-41d9-bf27-851f340035a4")
    ]
}

nonisolated func repairRows(_ value: Any?) -> [CampusJSON] {
    (value as? CampusJSON)?["data"] as? [CampusJSON] ?? value as? [CampusJSON] ?? []
}
nonisolated func repairText(_ value: Any?) -> String {
    guard let value, !(value is NSNull) else { return "" }
    if let obj = value as? CampusJSON { return obj.field("display_name","label","name","name_path","id") }
    return String(describing: value).serviceTrim
}
nonisolated extension Dictionary where Key == String, Value == Any {
    func display(_ keys: String...) -> String {
        for key in keys {
            let text = repairText(self[key])
            if !text.isEmpty { return text }
        }
        return ""
    }
    func ref(_ key: String) -> String {
        (self[key] as? CampusJSON)?.field("id","name") ?? display(key)
    }
}
nonisolated func condition(_ name: String, _ op: String, _ value: Any? = nil) -> CampusJSON {
    var simple: CampusJSON = ["name":name,"operator":op]
    simple["value"] = value
    return ["simple":simple]
}
nonisolated func repairSort(_ name: String, _ type: String = "asc") -> [CampusJSON] {
    [["name":name,"type":type]]
}

nonisolated enum RepairFolder: String, CaseIterable {
    case active = "进行中", finished = "已完成", draft = "草稿箱"
    var method: String {
        switch self {
        case .active: return "/v2/service/portal/workorderData/ongoingPage"
        case .finished: return "/v2/service/portal/workorderData/finishPage"
        case .draft: return "/v2/workorder/data/officePage"
        }
    }
    func query(_ uid: String, _ page: Int) -> [Any] {
        let applicant = condition("apply_user","eq",uid), creator = condition("create_user","eq",uid)
        let criteria: [CampusJSON]
        switch self {
        case .draft: criteria = [condition("flow_status","eq","NEW"),creator]
        case .active: criteria = [condition("id","in-lookup",["0","1"]),["or":[applicant,creator]]]
        case .finished:
            let status: CampusJSON = ["or":[condition("flow_status","ne","NEW"),condition("flow_status","isnull")]]
            criteria = [["and":[status,applicant]],condition("close_time","isnotnull")]
        }
        var attrs = ["id","type","code","service_catalog","apply_description","flow_status","create_time","start_time","classify","dynamic_title"]
        if self != .finished { attrs.append("apply_user") }
        attrs += self == .draft ? ["modify_time"] : ["process","process_instance_id"]
        if self == .finished { attrs += ["node_id","node_name","close_time"] }
        let filter: CampusJSON = ["attribute":["and":criteria],"query":""]
        let params: CampusJSON = ["attributes":attrs,"filter":filter,"orders":repairSort(self == .draft ? "create_time" : "start_time","desc"),
                                  "pageSize":"10","pageIndex":String(page)]
        return ["37ea4a70-af77-4c1a-9422-7582afc0de41",params]
    }
}

nonisolated struct RepairOrder: Identifiable {
    var raw: CampusJSON
    var id: String { raw.display("id") }
    var type: String { raw.ref("type").or(raw.display("workorder_type")) }
    var description: String { raw.display("wtmsh","apply_description","description") }
    var title: String { raw.display("dynamic_title","title").or(description).or(raw.display("code")) }
    var status: String {
        switch raw.display("flow_status","node_name") {
        case "NEW": return "草稿"
        case "CLOSED": return "已完成"
        case let value: return value
        }
    }
    var location: String { raw.display("bxdd","bxddz","gzhdd","gzdd","address","location","xxdz","dd") }
    var catalog: RepairCatalog? {
        if let match = RepairCatalog.all.first(where: { $0.id == raw.ref("service_catalog") }) { return match }
        if let match = RepairCatalog.all.first(where: { $0.process == raw.ref("process") }) { return match }
        let hint = raw.display("service_catalog") + raw.display("type") + title
        for (i, pattern) in ["后勤","网络|校园网","一校通|一卡通","业务|信息系统"].enumerated() where !hint.captures(pattern).isEmpty {
            return RepairCatalog.all[i]
        }
        return nil
    }
    func params(_ action: CampusJSON, name: String, account: String) -> [Any] {
        let node = action.ref("possessor").or(raw.display("node_id")).or(raw.ref("flow_status"))
        let priority = (raw["priority_group"] as? CampusJSON)?.field("name") ?? raw.display("priority_group")
        var data: CampusJSON = ["id":id,"type":type,"source":"mobile","priority_group":priority.or("2"),
                                "xm":raw.display("xm","apply_user").or(name),"xgh":raw.display("xgh").or(account),
                                "lxfs":raw.display("lxfs","phone")]
        if !description.isEmpty { data["wtmsh"] = description }
        if !raw.display("bchshm").isEmpty { data["bchshm"] = raw.display("bchshm") }
        let args: [CampusJSON] = [["id":id,"type":type,"node":node],data,["service_catalog":raw.ref("service_catalog")]]
        return [action.field("id"),args,[String]()]
    }
}

nonisolated struct RepairChoice: Identifiable {
    let id, label: String
    var object: CampusJSON { ["id":id,"display_name":label] }
}

nonisolated struct RepairField: Identifiable {
    let meta: CampusJSON
    var id: String { meta.display("name") }
    var label: String { meta.display("label","name") }
    var editor: String { meta.display("editor") }
    var mobile: Bool { ["lxfs","phone","mobile","sjh"].contains(id) || label.contains("手机") || label.contains("联系电话") }
    var required: Bool { meta.flag("required") == true || (meta["validate"] as? CampusJSON)?.flag("required") == true }
    var hidden: Bool { meta.flag("hidden") == true }
    var readonly: Bool { meta.flag("readonly") == true }
    var upload: Bool { ["upload","image","file"].contains(editor) || ["scwttp","uploadimage","zjsmj"].contains(id) }
    var project: Bool { label.trimmingCharacters(in: CharacterSet(charactersIn: "：:* ")) == "报修项目" }
    var area: Bool { label.contains("报修区域") || label.contains("所在园区") }
    var facility: Bool { id == "bxd" || label.contains("报修设施") }
    var building: Bool { label.contains("楼栋") || label.contains("所在楼宇") }
    var choice: Bool {
        id != "yyrq" && (id == "yywxsj" || project || label.contains("所在园区") || label.contains("所在楼栋") ||
            ["lookup","reference","radiogroup","priority","select"].contains(editor))
    }
    var date: Bool {
        id == "yyrq" || (!choice && (["date","datepicker","datetimepicker"].contains(editor) ||
            meta.display("dataType") == "DATE" || label.contains("日期") || id.lowercased().contains("date")))
    }
    var booking: Bool { date && (id == "yyrq" || label.contains("预约")) }
    var slot: Bool { choice && (["yywxsj","yysd"].contains(id) || !label.captures("预约时|预约段|可选时段").isEmpty) }
    var rank: Int { booking ? 0 : (slot ? 1 : 2) }
    var parent: String
    var parkBuilding: Bool
    var projectKey = "bxxm"
    init(_ data: CampusJSON) {
        meta = data
        parent = data.display("dependsOn","parentField")
        parkBuilding = data.display("label","name").contains("所在楼栋")
    }
    var options: [CampusJSON] {
        let rows = repairRows(meta["options"])
        return rows.isEmpty ? repairRows(meta["items"]) : rows
    }
    static let projects = [("电工类","供（用）电设施"),("水工类","供（用）水设施"),("泥瓦工类","排水设施"),
                           ("木工类","基础设施"),("学生宿舍功能性服务设施","学生宿舍功能性服务设施")]
    static func matches(_ area: String, id: String, links: [String], path: String) -> Bool {
        var short = area
        for suffix in ["园区","校区","片区","区域","区"] where short.hasSuffix(suffix) { short.removeLast(suffix.count) }
        if !links.isEmpty { return links.contains { [id,area,short].contains($0) } }
        return !short.isEmpty && path.contains(short)
    }
}

nonisolated struct RepairForm {
    let catalog: RepairCatalog
    let node, type, rule, submit, draft: String
    var initial: CampusJSON
    var fields: [RepairField]
    var values = CampusJSON()
    var files = [String:[CampusJSON]]()
    var id: String { initial.field("id") }
    var hasSchedule: Bool {
        fields.contains { !$0.hidden && $0.id == "yyrq" } && fields.contains { !$0.hidden && $0.id == "yywxsj" }
    }
    var weekly: Bool { catalog.id == RepairCatalog.all[0].id && hasSchedule }
    var canSave: Bool { !draft.isEmpty && draft != submit }

    init(catalog: RepairCatalog, initial: CampusJSON, node: String, type: String, construct: CampusJSON, actions: [CampusJSON]) {
        self.catalog = catalog
        self.initial = initial
        self.node = node
        self.type = type
        rule = repairRows(construct["rules"]).first?.field("rule_id") ?? ""
        submit = actions.first { $0.display("name") == "提交" || $0.display("display_name") == "提交" }?.field("id") ?? ""
        draft = actions.first { ($0.display("name") + $0.display("display_name")).contains("草稿") }?.field("id") ?? ""
        var seen = Set<String>()
        let list = repairRows(construct["components"]).map(RepairField.init).filter {
            !$0.id.isEmpty && !["group","label"].contains($0.editor) && seen.insert($0.id).inserted
        }.sorted { $0.rank < $1.rank }
        let area = list.first { $0.area && !$0.hidden }
        let date = list.first { $0.booking && !$0.hidden }
        fields = list.map { item in
            var field = item
            if field.building, let area {
                field.parent = area.id
                field.parkBuilding = area.label.contains("所在园区") || catalog.id != RepairCatalog.all[0].id
            }
            if field.facility {
                field.parent = area?.id ?? "bxqy"
                field.projectKey = list.first { $0.project && !$0.hidden }?.id ?? "bxxm"
            }
            if field.slot, let date { field.parent = date.id }
            return field
        }
        for f in fields {
            if initial.display(f.id).isEmpty && !f.choice {
                let key = f.label.filter { $0.isLetter }
                if ["姓名","报修人姓名","申请人姓名","联系人姓名"].contains(key) { self.initial[f.id] = initial["xm"] }
                if ["学号","学工号","工号","学号工号","工号学号","报修人学号"].contains(key) { self.initial[f.id] = initial["xgh"] }
            }
            if let value = self.initial[f.id], !(value is NSNull) { values[f.id] = value }
            else { values[f.id] = f.meta["defaultValue"] }
            if f.upload { values[f.id] = 0 }
        }
    }

    mutating func change(_ f: RepairField, _ value: Any) {
        values[f.id] = value
        for child in fields where child.parent == f.id || (child.facility && child.projectKey == f.id) { values[child.id] = "" }
    }
    func invalid(_ f: RepairField) -> Bool {
        guard !f.hidden else { return false }
        let text = values.display(f.id)
        if f.required && (f.upload ? files[f.id,default:[]].isEmpty : text.isEmpty) { return true }
        return !text.isEmpty && ((f.mobile && !text.campusMobile) || (f.date && SchoolDate.parse(text) == nil))
    }
    func params(saving: Bool) throws -> [Any] {
        guard (saving ? canSave : !submit.isEmpty) else { throw ServiceMessage("当前表单不支持该操作") }
        var data = initial.merging(values) { _, value in value }
        for f in fields where data[f.id] == nil {
            if f.upload { data[f.id] = 0 } else { data[f.id] = NSNull() }
        }
        for (key, value) in data {
            if let id = (value as? CampusJSON)?["id"] { data[key] = id }
            else if key == "yyrq" || key.lowercased().contains("date") || fields.contains(where: { $0.id == key && $0.date }) {
                let text = repairText(value)
                if text.isEmpty { data[key] = NSNull() }
                else if let date = SchoolDate.parse(text) { data[key] = date.milliseconds }
            }
        }
        let args: [CampusJSON] = [["id":id,"type":type,"node":node],data,["service_catalog":catalog.id]]
        var result: [Any] = [saving ? draft : submit,args]
        if !rule.isEmpty { result.append([rule]) }
        return result
    }
    func dateParams(_ day: Date) throws -> [Any] {
        let ruleID = catalog.id == RepairCatalog.all[0].id ? "30b479a2-b6ec-11eb-9936-bf3733cf87f5" : rule
        guard !ruleID.isEmpty else { throw ServiceMessage("未获取到预约时段规则，请重新查询") }
        var data = CampusJSON()
        for f in fields {
            let raw = values[f.id] ?? initial[f.id]
            let value = (raw as? CampusJSON)?["id"] ?? raw
            if repairText(value).isEmpty { data[f.id] = NSNull() }
            else { data[f.id] = value }
        }
        data.merge(["id":id,"type":type,"service_catalog":catalog.id,"apply_user":initial.ref("apply_user"),
                    "yywxsj":NSNull(),"yyrq":day.milliseconds]) { _, new in new }
        return [ruleID,["type":"fieldChange","param":"yyrq"],["data":data,"params":CampusJSON()]]
    }
}

nonisolated extension Date {
    var milliseconds: Int64 { Int64((timeIntervalSince1970 * 1000).rounded()) }
    var repairWeekend: Bool { [1,7].contains(SchoolDate.calendar.component(.weekday, from: self)) }
    static func repairWeek(_ date: Date = Date()) -> [Date] {
        let c = SchoolDate.calendar
        return (0...5).compactMap { c.date(byAdding: .day, value: $0, to: c.startOfDay(for: date)) }
    }
}

nonisolated struct RepairSchedule {
    let message: String
    let slots: [RepairChoice]
    let full: Set<String>
    let fetched = Date()
    var soldOut: Bool { message.contains("无可预约") || message.contains("已满") }
    func accepts(_ code: String) -> Bool { message.isEmpty && !full.contains(code) && slots.contains { $0.id == code } }
    init(_ text: String, options: [RepairChoice], excluded: Set<String>) {
        var seen = Set<String>()
        var items = options.filter { seen.insert($0.id).inserted }
        for code in excluded where !seen.contains(code) && !code.captures(#"^\d{1,2}_\d{1,2}$"#).isEmpty {
            let label = code.split(separator: "_").map { String(format: "%02d:00", Int($0) ?? 0) }.joined(separator: "–")
            items.append(RepairChoice(id: code, label: label))
        }
        func hour(_ item: RepairChoice) -> Int { Int(item.id.prefix { $0 != "_" }) ?? Int.max }
        slots = items.sorted { hour($0) < hour($1) }
        full = text.contains("无可预约") || text.contains("已满") ? Set(items.map(\.id)) : excluded
        if !text.isEmpty { message = text }
        else if options.isEmpty { message = "未获取到预约时段，请重新选择日期" }
        else if items.allSatisfy({ excluded.contains($0.id) }) { message = "当天无可预约时段，请重新选择预约日期" }
        else { message = "" }
    }
}
