import SwiftUI
import Combine
import Network

@MainActor final class ScoreModel: ObservableObject {
    @Published var terms = [Semester]()
    @Published var selected = ""
    @Published var grades = [Grade]()
    @Published var exams = [LevelExam]()
    @Published var transcript: Transcript?
    @Published var lastDesktop: Date?
    @Published var lastExam: Date?
    @Published var busy = false
    @Published var error: String?
    @Published var retry = 0
    private var monitor: NWPathMonitor?
    func watch(_ active: Bool) {
        monitor?.cancel()
        monitor = nil
        if active {
            let path = NWPathMonitor()
            path.start(queue: DispatchQueue(label: "score.reachability"))
            monitor = path
        }
    }
    func retryDesktop(_ client: ServiceClient) async {
        guard retry > 0 else { return }
        do {
            let delay = [1,2,5,10,20,30][min(retry-1,5)]
            try await Task.sleep(for: .seconds(delay))
            while busy || monitor?.currentPath.status != .satisfied { try await Task.sleep(for: .seconds(1)) }
            try Task.checkCancellation()
            await load(client, exam: false, force: true)
        } catch {}
    }
    private var cache = [String: [Grade]]()

    func load(_ client: ServiceClient, exam: Bool, force: Bool = false, term: String? = nil) async {
        guard !busy else { return }
        if let term {
            selected = term
            grades = cache[term] ?? []
            error = nil
            if cache[term] != nil { return }
        } else if !force, error == nil, let stamp = exam ? lastExam : lastDesktop,
                  (0..<600).contains(Date().timeIntervalSince(stamp)) { return }
        busy = true
        defer { busy = false }
        error = nil
        let desktop = DesktopScores(client: client)
        let mobile = AcademicGateway(client: client)
        do {
            if exam {
                let rows = try await desktop.exams()
                try Task.checkCancellation()
                exams = rows
                lastExam = Date()
            } else if term == nil {
                do {
                    let result = try await desktop.courses()
                    try Task.checkCancellation()
                    apply(result)
                } catch {
                    try Task.checkCancellation()
                    if let cause = error as? CampusError {
                        switch cause {
                        case .loginProblem, .unsupportedAuthentication, .serviceHTTP(status: 403):
                            retry = 0
                            throw cause
                        default: break
                        }
                    }
                    retry += 1
                    if transcript != nil || !grades.isEmpty { return }
                    let choices = try await mobile.semesters()
                    try Task.checkCancellation()
                    terms = choices
                    if !terms.contains(where: { $0.id == selected }) {
                        selected = terms.first(where: \.current)?.id ?? terms.first?.id ?? ""
                    }
                    grades = cache[selected] ?? []
                }
            }
            if !exam && transcript == nil && !selected.isEmpty {
                let rows = try await mobile.grades(selected)
                try Task.checkCancellation()
                cache[selected] = rows
                grades = rows
            }
            try? await client.coordinator.saveSession()
        } catch {
            guard !Task.isCancelled else { return }
            if !exam, let cause = error as? CampusError {
                switch cause {
                case .sessionExpired, .loginProblem, .unsupportedAuthentication: retry = 0
                default: break
                }
            }
            self.error = error.localizedDescription
        }
    }

    var latestTerm: String { terms.first { !$0.id.isEmpty && $0.id != "学期未知" }?.id ?? "" }

    func apply(_ result: Transcript) {
        var groups = Dictionary(grouping: result.grades, by: { $0.term.isEmpty ? "学期未知" : $0.term })
        terms = [Semester(id: "", name: "全部学期")] + groups.keys.sorted(by: >).map { Semester(id: $0, name: $0) }
        if (transcript == nil && selected.isEmpty) || !terms.contains(where: { $0.id == selected }) {
            selected = latestTerm
        }
        groups[""] = result.grades
        cache = groups
        grades = groups[selected] ?? []
        transcript = result
        lastDesktop = Date()
        retry = 0
    }
}

private struct CourseFilter: Equatable {
    var term = ""
    var query = ""
    var nature = ""
    var exam = ""

    func matches(_ grade: Grade) -> Bool {
        let key = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return (key.isEmpty || grade.name.localizedCaseInsensitiveContains(key) ||
                grade.fields["课程编号"]?.localizedCaseInsensitiveContains(key) == true) &&
            (nature.isEmpty || grade.fields["课程性质"] == nature) &&
            (exam.isEmpty || grade.fields["考试性质"] == exam)
    }
}

struct ScoreView: View {
    let client: ServiceClient
    @ObservedObject var model: ScoreModel
    @State private var feedback: CampusFeedback?
    @Environment(\.scenePhase) private var phase
    @State private var tab = 0
    @State private var sort = 0
    @State private var detail: ScoreDetail?

    @State private var filter = CourseFilter()

    private var sorted: [Grade] {
        let rows = model.transcript == nil ? model.grades : model.grades.filter(filter.matches)
        switch sort {
        case 1: return rows.sorted { (Double($0.score) ?? -1) > (Double($1.score) ?? -1) }
        case 2: return rows.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        default: return rows
        }
    }

    private func metrics(_ rows: [Grade]) -> [(String, String)] {
        let summary = model.selected.isEmpty && filter == CourseFilter() ? model.transcript?.summary ?? [:] : [:]
        var values = [("课程数量", summary["所修门数"] ?? String(rows.count)),
                      ("总学分", summary["所修总学分"] ?? Grade.credits(rows))]
        for key in ["平均学分绩点", "平均成绩"] {
            if let value = summary[key] { values.append((key, value)) }
        }
        return values
    }

    var body: some View {
        VStack(spacing: 12) {
            CampusRecordTabs(folders: ["课程成绩", "等级考试成绩"], selected: $tab, enabled: !model.busy)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    if let date = tab == 0 ? model.lastDesktop : model.lastExam {
                        Text("电脑端教务 · 更新于 \(CampusClock.format(date, "MM-dd HH:mm"))").font(.caption)
                    } else if tab == 0 && !model.terms.isEmpty { Text("移动端教务").font(.caption) }
                    HStack {
                        if tab == 0 {
                            Menu(model.terms.first { $0.id == model.selected }?.name ?? "学期") {
                                ForEach(model.terms) { term in
                                    Button(term.name) { Task { await model.load(client, exam: false, term: term.id) } }
                                }
                            }
                            Image(systemName: "chevron.down").font(.caption)
                            Spacer()
                            if let transcript = model.transcript {
                                RecordFilter(title: "筛选成绩", current: CourseFilter(term: model.selected, query: filter.query,
                                             nature: filter.nature, exam: filter.exam), defaults: CourseFilter(term: model.latestTerm),
                                             apply: { value in
                                    filter = CourseFilter(query: value.query, nature: value.nature, exam: value.exam)
                                    if value.term != model.selected {
                                        Task { await model.load(client, exam: false, term: value.term) }
                                    }
                                }) { draft in
                                    FilterOptions(title: "学期", keys: model.terms.map(\.id),
                                                  labels: ["": "全部学期"], selection: draft.term)
                                    Section("课程") { TextField("课程名称或编号", text: draft.query) }
                                    FilterOptions(title: "课程性质", keys: [""] + Set(transcript.grades.compactMap { $0.fields["课程性质"] }).sorted(),
                                                  labels: ["": "全部"], selection: draft.nature)
                                    FilterOptions(title: "考试性质", keys: [""] + Set(transcript.grades.compactMap { $0.fields["考试性质"] }).sorted(),
                                                  labels: ["": "全部"], selection: draft.exam)
                                }
                            }
                            Picker("排序", selection: $sort) {
                                Text("默认顺序").tag(0)
                                Text("成绩降序").tag(1)
                                Text("课程名称").tag(2)
                            }.pickerStyle(.menu)
                        } else {
                            Text("考试记录（\(model.exams.count)）").font(HUNAUTypography.titleMedium)
                            Spacer()
                        }
                        Button { Task { await refresh() } } label: {
                            Image(systemName: "arrow.clockwise").frame(width: 44, height: 44)
                        }.accessibilityLabel("刷新成绩")
                    }.disabled(model.busy)
                    if model.busy { ProgressView() }

                    if tab == 0 { courseList } else { examList }
                }.padding(.vertical, 12)
            }
            .recordEmpty(!model.busy && model.error == nil && (tab == 0 ? sorted.isEmpty : model.exams.isEmpty),
                         tab == 0 ? "graduationcap" : "medal", tab == 0 ? "暂无成绩" : "暂无考试")
            .refreshable { await refresh() }
        }
        .padding(.horizontal, 16)
        .task(id: "\(phase)-\(tab)") {
            guard phase == .active else { return }
            model.watch(true)
            if tab != 0 || model.retry == 0 { await model.load(client, exam: tab == 1) }
        }
        .task(id: "\(phase)-\(tab)-\(model.retry)") {
            if phase == .active && tab == 0 { await model.retryDesktop(client) }
        }
        .onDisappear { model.watch(false) }
        .onChange(of: model.error) { message in
            if let message { feedback = CampusFeedback(message,.failure) }
        }
        .campusFeedback($feedback)
        .sheet(item: $detail) { $0 }
    }

    private func refresh() async { await model.load(client, exam: tab == 1, force: true) }

    @ViewBuilder private var courseList: some View {
        let rows = sorted
        if !rows.isEmpty { ScoreGrid(values: metrics(rows)).padding().campusGlass() }
        ForEach(rows) { row in
            Button { detail = ScoreDetail(title: "成绩详情", fields: row.fields) } label: {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text(row.name).font(HUNAUTypography.titleMedium)
                        Spacer()
                        if row.failed { Text("未通过").foregroundStyle(HUNAUColors.failure) }
                    }
                    Text(["开课学期","课程性质","学分"].compactMap { key -> String? in
                        guard let value = row.fields[key] else { return nil }
                        return key == "学分" ? value + " 学分" : value
                    }.joined(separator: " · ")).font(.caption)
                    ScoreGrid(values: [("总成绩", row.score), ("平时成绩", row.usual ?? "—"),
                                       ("期末成绩", row.final ?? "—"), ("绩点", row.points ?? "—")])
                }.padding().campusGlass()
            }.buttonStyle(CampusPressStyle())
        }
    }

    @ViewBuilder private var examList: some View {
        ForEach(model.exams) { exam in
            Button {
                detail = ScoreDetail(title: exam.name, fields: exam.details.merging(["考级时间": exam.date]) { a, _ in a })
            } label: {
                VStack(spacing: 12) {
                    HStack {
                        Text(exam.name).font(HUNAUTypography.titleMedium)
                        Spacer()
                        if let passed = exam.passed {
                            Text(passed ? "通过" : "未通过").foregroundStyle(passed ? HUNAUColors.success : HUNAUColors.failure)
                        }
                    }
                    HStack {
                        Text(exam.date).font(.caption)
                        Spacer()
                        Text(exam.details["总分"] ?? exam.details["总评等级"] ?? "暂无").font(HUNAUTypography.titleLarge)
                    }
                }.padding().campusGlass()
            }.buttonStyle(CampusPressStyle())
        }
    }
}

private struct ScoreGrid: View {
    let values: [(String, String)]
    var body: some View {
        HStack {
            ForEach(values, id: \.0) { value in
                VStack(spacing: 6) {
                    Text(value.0).font(.caption).lineLimit(1).minimumScaleFactor(0.7)
                    Text(value.1).font(HUNAUTypography.titleLarge).minimumScaleFactor(0.65)
                }.frame(maxWidth: .infinity)
            }
        }
    }
}

private struct ScoreDetail: View, Identifiable {
    let id = UUID()
    let title: String
    let fields: [String: String]
    var body: some View {
        CampusDetailSheet(title: title) {
            List(fields.keys.sorted(), id: \.self) { key in
                LabeledContent(key, value: fields[key] ?? "—")
            }
        }
    }
}
