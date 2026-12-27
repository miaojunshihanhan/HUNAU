import SwiftUI
import Foundation

private nonisolated let surveyPath = "fwk/wjdc/stu/"
private nonisolated let surveyPage = "https://xgxt.hunau.edu.cn/wap/menu/fwk/wjdc/stu/xs_wjdc"

nonisolated struct SurveyRow: Sendable {
    let task, title, start, end: String
    let done: Bool
    var status: Int {
        if done { return 2 }
        let clock = DateFormatter()
        clock.locale = Locale(identifier: "en_US_POSIX")
        clock.timeZone = TimeZone(identifier: "Asia/Shanghai")
        clock.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return !end.isEmpty && String(end.replacingOccurrences(of: "T", with: " ").prefix(19)) < clock.string(from: Date()) ? 3 : 1
    }
}

nonisolated struct SurveyField: Identifiable, Sendable {
    let id, title, kind: String
    let required, multi: Bool
    let options: [(String,String)]
    var answers: [String]

    init(_ raw: CampusJSON) throws {
        id = raw.field("dm")
        title = [raw.field("stmc"),raw.field("stsm")].filter { !$0.isEmpty }.joined(separator: "\n")
        let type = raw.field("stType")
        kind = type == "4" ? raw.field("txType") : ""
        required = raw.field("btInd") == "1"
        multi = type == "2"
        let choices = (raw["stxxList"] as? [CampusJSON] ?? []).map { ($0.field("dm"), $0.field("mc","name")) }
        guard !id.isEmpty, !choices.isEmpty || !["1","2"].contains(type) else { throw CampusError.invalidResponse }
        options = choices
        let value = raw.field("jg")
        answers = choices.isEmpty ? [value] : value.components(separatedBy: CharacterSet(charactersIn: ",，、;；"))
            .map { $0.serviceTrim }.filter { !$0.isEmpty }.map { v in choices.first { $0.1 == v }?.0 ?? v }
    }

    var valid: Bool {
        guard let first = answers.first?.serviceTrim, !first.isEmpty else { return !required }
        if !options.isEmpty { return answers.allSatisfy { v in options.contains { $0.0 == v } } }
        if kind == "2" { return first.range(of: "^[+0-9 -]{6,20}$", options: .regularExpression) != nil }
        if ["3","4"].contains(kind) {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyy-MM-dd"
            guard let date = formatter.date(from: first) else { return false }
            return formatter.string(from: date) == first
        }
        return true
    }
}

private nonisolated struct SurveyPaper: Sendable {
    let row: SurveyRow
    let key: String
    let editable: Bool
    var fields: [SurveyField]
}

private extension LeaveAPI {
    func surveys() async throws -> [SurveyRow] {
        let query = "bSortable_0=false&bSortable_1=false&iSortingCols=1&iDisplayStart=0&iDisplayLength=50&iSortCol_0=3&sSortDir_0=desc"
        let url = try endpoint("tabledata/" + surveyPath + "xs_wjdc", query)
        let data = try await read(url, referer: surveyPage).text().object()
        guard let list = data["aaData"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        return list.map { r in
            SurveyRow(task: r.field("TASK_TIME_M"), title: r.field("MC"), start: r.field("KSSJ"), end: r.field("JSSJ"),
                      done: ["ZT","SHZT","DONE_IND"].contains { r.field($0) == "1" })
        }
    }

    func paper(_ row: SurveyRow) async throws -> SurveyPaper {
        guard !row.task.isEmpty else { throw CampusError.invalidResponse }
        let url = try endpoint("json/" + surveyPath + "ks_sj/sjvo", "tasktime=" + row.task.queryValue + "&busType=")
        let data = try await read(url, referer: surveyPage).text().object()
        guard let list = data["stList"] as? [CampusJSON], !list.isEmpty else { throw CampusError.invalidResponse }
        let fields = try list.map(SurveyField.init)
        guard Set(fields.map(\.id)).count == fields.count else { throw CampusError.invalidResponse }
        return SurveyPaper(row: row, key: data.field("jgM"), editable: row.status == 1 && data.field("canSubmit").or("1") == "1", fields: fields)
    }

    func submit(_ paper: SurveyPaper) async throws -> Bool {
        guard paper.editable, paper.row.status == 1, !paper.key.isEmpty else { throw CampusError.invalidResponse }
        // 多选必须重复题目字段，不能用字典编码。
        var pairs = [String]()
        for field in paper.fields {
            for value in field.answers.isEmpty ? [""] : field.answers {
                pairs.append(field.id.queryValue + "=" + value.queryValue)
            }
        }
        pairs.append("ks_jgdm=" + paper.key.queryValue + "&wzDz=&wzZb=&wzLy=&operationType=")
        let body = ServiceBody(data: Data(pairs.joined(separator: "&").utf8), type: "application/x-www-form-urlencoded")
        let url = try endpoint(surveyPath + "ks_sj/submit")
        let headers = ["Referer":surveyPage, "X-Requested-With":"XMLHttpRequest"]
        let data = try await client.request(url, hosts: ["xgxt.hunau.edu.cn"], headers: headers, body: body).text().object()
        guard let result = data["result"] as? Bool else { throw CampusError.invalidResponse }
        return result
    }
}

struct SurveyView: View {
    let client: ServiceClient
    private var api: LeaveAPI { LeaveAPI(client: client) }
    @StateObject private var action = ServiceAction()
    @State private var rows: [SurveyRow]?
    @State private var filter = 0
    @State private var paper: SurveyPaper?
    @State private var confirm = false
    private let states = ["全部","待填写","已提交","已截止"]
    private var visible: [SurveyRow] { (rows ?? []).filter { filter == 0 || $0.status == filter } }

    private func refresh() { action.run { rows = try await api.surveys() } }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                CampusHeader(title: "假期去向问卷")
                CampusRecordTabs(folders: states, selected: $filter)
                ServiceFeedback(action: action)
                ForEach(Array(visible.enumerated()), id: \.offset) { _, row in
                    Button { action.run { paper = try await api.paper(row) } } label: {
                        ServiceSection(title: row.title) {
                            Text(states[row.status]).foregroundStyle(HUNAUColors.primary)
                            Text(row.start + " 至 " + row.end).font(.footnote)
                        }
                    }.buttonStyle(.plain)
                }
            }.padding(16).disabled(action.busy)
        }
        .recordEmpty(rows != nil && visible.isEmpty && !action.busy && action.failure.isEmpty, "list.clipboard", "暂无问卷")
        .safeAreaInset(edge: .top) {
            ServiceTopBar { Button("刷新", action: refresh).disabled(action.busy) }.padding(.horizontal,16)
        }
        .task { if rows == nil { refresh() } }
        .sheet(isPresented: Binding(get: { paper != nil }, set: { if !$0 { paper = nil } })) {
            if let draft = Binding($paper) {
                CampusDetailSheet(title: draft.wrappedValue.row.title, closeTitle: "关闭", onClose: { paper = nil }, closeDisabled: action.busy) {
                    List {
                        ServiceFeedback(action: action)
                        ForEach(draft.fields) { $field in
                            Section((field.required ? "* " : "") + field.title) {
                                SurveyInput(field: $field).disabled(!draft.wrappedValue.editable)
                            }
                        }
                        if draft.wrappedValue.editable && draft.wrappedValue.key.isEmpty {
                            Text("问卷缺少提交标识，请刷新重试")
                        }
                        if draft.wrappedValue.editable {
                            CampusActionButton(label: "提交问卷", action: { confirm = true },
                                               enabled: !draft.wrappedValue.key.isEmpty && draft.wrappedValue.fields.allSatisfy(\.valid))
                        }
                    }.disabled(action.busy)
                }
                .interactiveDismissDisabled(action.busy)
                .alert("确认提交问卷？", isPresented: $confirm) {
                    Button("取消", role: .cancel) {}
                    Button("确认") { send(draft.wrappedValue) }
                }
            }
        }
    }

    private func send(_ draft: SurveyPaper) {
        action.run {
            let result = try? await api.submit(draft)
            if result == false { throw ServiceMessage("提交失败，请检查答案") }
            // 写入超时仅查列表，不自动重新提交。
            rows = try? await api.surveys()
            paper = nil
            let done = rows?.contains { $0.task == draft.row.task && $0.done } == true
            action.message = result == true || done ? "问卷已提交" : "提交结果未确认，请刷新核对"
            if rows == nil { action.message += "，列表刷新失败" }
        }
    }
}

private struct SurveyInput: View {
    @Binding var field: SurveyField
    private static let day: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()
    var body: some View {
        if field.options.isEmpty && ["3","4"].contains(field.kind) {
            let value = field.answers.first ?? ""
            if value.isEmpty {
                Button("选择日期") { field.answers = [Self.day.string(from: Date())] }
            } else {
                DatePicker("日期", selection: Binding(get: { Self.day.date(from: value) ?? Date() },
                    set: { field.answers = [Self.day.string(from: $0)] }), displayedComponents: .date)
                if !field.required { Button("清除日期") { field.answers = [] } }
            }
        } else if field.options.isEmpty {
            let hint = field.kind == "2" ? "电话号码" : (["3","4"].contains(field.kind) ? "yyyy-MM-dd" : "请输入")
            TextField(hint, text: Binding(get: { field.answers.first ?? "" }, set: { field.answers = [$0] }))
                .keyboardType(field.kind == "2" ? .phonePad : .default)
        } else {
            ForEach(field.options.indices, id: \.self) { i in
                let option = field.options[i]
                let selected = field.answers.contains(option.0)
                Button(option.1) {
                    if !field.multi { field.answers = [option.0] }
                    else if selected { field.answers.removeAll { $0 == option.0 } }
                    else { field.answers.append(option.0) }
                }.buttonStyle(.borderless).foregroundStyle(selected ? Color.white : Color.primary)
                    .listRowBackground(selected ? HUNAUColors.action : Color.clear)
            }
        }
    }
}
