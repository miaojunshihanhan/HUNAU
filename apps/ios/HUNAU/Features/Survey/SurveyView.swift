import SwiftUI

struct SurveyView: View {
    let client: ServiceClient
    @Binding var noticeTitle: String?
    private var api: StudentClient { StudentClient(client: client, page: surveyPage) }
    @StateObject private var action = ServiceAction()
    @State private var rows: [SurveyRow]?
    @State private var filter = 0
    @State private var paper: SurveyPaper?
    @State private var confirm = false
    @State private var detailFeedback: CampusFeedback?
    @State private var listFeedback: CampusFeedback?
    @State private var afterDismiss: CampusFeedback?
    private let states = ["全部","待填写","已提交","已截止"]
    private var visible: [SurveyRow] { (rows ?? []).filter { filter == 0 || $0.status == filter } }

    private func heading(_ row: SurveyRow, font: Font) -> some View {
        HStack(alignment: .top, spacing: 8) {
            Text(row.title).font(font).fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            if row.done {
                Text(states[row.status]).foregroundStyle(HUNAUColors.success).fixedSize()
            }
        }
    }

    private func refresh() {
        action.run {
            let list = try await api.surveys()
            rows = list
            if let title = noticeTitle {
                noticeTitle = nil
                let exact = list.filter { $0.title == title }
                let matches = exact.isEmpty ? list.filter { $0.title.count >= 4 && title.contains($0.title) } : exact
                if matches.count == 1 { paper = try await api.paper(matches[0]) }
            }
        }
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                CampusHeader(title: "假期去向问卷")
                CampusRecordTabs(folders: Array(states.prefix(3)), selected: $filter)
                ServiceFeedback(action: action)
                ForEach(Array(visible.enumerated()), id: \.offset) { _, row in
                    Button { action.run { paper = try await api.paper(row) } } label: {
                        ServiceSection(title: "") {
                            heading(row, font: HUNAUTypography.titleMedium)
                            if !row.done { Text(states[row.status]).foregroundStyle(HUNAUColors.primary) }
                            Text(row.start + " 至 " + row.end).font(.footnote)
                        }
                    }.buttonStyle(.plain)
                }
            }.padding(16).disabled(action.busy)
        }
        .recordEmpty(rows != nil && visible.isEmpty && !action.busy && action.failure.isEmpty, "list.clipboard", "暂无问卷")
        .safeAreaInset(edge: .top) {
            ServiceTopBar { CampusRefreshAction(label: "刷新假期去向问卷", enabled: !action.busy, action: refresh) }.padding(.horizontal,16)
        }
        .task { if rows == nil { refresh() } }
        .onChange(of: action.failure) { reason in
            guard !reason.isEmpty else { return }
            if paper == nil { listFeedback = CampusFeedback(reason,.failure) }
            else { detailFeedback = CampusFeedback(reason,.failure) }
        }
        .campusFeedback($listFeedback)
        .sheet(isPresented: Binding(get: { paper != nil }, set: { if !$0 { paper = nil } }), onDismiss: {
            detailFeedback = nil
            listFeedback = afterDismiss
            afterDismiss = nil
        }) {
            if let draft = Binding($paper) {
                let row = draft.wrappedValue.row
                let status = row.status
                CampusDetailSheet(title: "问卷详情", closeTitle: "关闭", onClose: { paper = nil }, closeDisabled: action.busy) {
                    List {
                        ServiceFeedback(action: action)
                        Section("假期去向问卷") {
                            heading(row, font: .headline)
                            if !row.done {
                                LabeledContent("状态") {
                                    Text(states[status]).bold().foregroundStyle(status == 1 ? Color.blue : Color.secondary)
                                }
                            }
                            if !row.start.isEmpty {
                                LabeledContent("开始时间") { Text(row.start).foregroundStyle(.blue) }
                            }
                            if !row.end.isEmpty {
                                LabeledContent("截止时间") { Text(row.end).foregroundStyle(.red) }
                            }
                        }
                        Section {
                            ForEach(draft.wrappedValue.fields.indices, id: \.self) { index in
                                let field = draft.wrappedValue.fields[index]
                                HStack(alignment: .firstTextBaseline) {
                                    Text("\(index + 1).").font(.headline).foregroundStyle(.blue)
                                    Text(field.title).font(.headline).foregroundStyle(.primary)
                                    Spacer()
                                    if field.required {
                                        Text("必填").foregroundStyle(.red).fixedSize()
                                    }
                                }.textCase(nil)
                                if draft.wrappedValue.editable {
                                    SurveyInput(field: draft.fields[index])
                                } else {
                                    let answer = field.answers.map { value in
                                        field.options.first { $0.0 == value }?.1 ?? value
                                    }.joined(separator: "、")
                                    Text(answer.isEmpty ? "未填写" : answer).textSelection(.enabled)
                                }
                            }
                        }
                        if draft.wrappedValue.editable && draft.wrappedValue.key.isEmpty {
                            Text("问卷缺少提交标识，请刷新重试")
                        }
                    }
                    .scrollDismissesKeyboard(.interactively)
                    // 只预留滚动末尾的空间，按钮四周保持透明。
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        if draft.wrappedValue.editable {
                            CampusActionButton(label: row.done ? "重新提交" : "提交问卷", action: { confirm = true },
                                               enabled: !draft.wrappedValue.key.isEmpty && draft.wrappedValue.fields.allSatisfy(\.valid))
                                .padding(.horizontal, 16).padding(.vertical, 8)
                        }
                    }.disabled(action.busy)
                }
                .campusFeedback($detailFeedback, alignment: .top)
                .interactiveDismissDisabled(action.busy)
                .alert(row.done ? "确认重新提交问卷？" : "确认提交问卷？", isPresented: $confirm) {
                    Button("取消", role: .cancel) {}
                    Button("确认") { send(draft.wrappedValue) }
                }
            }
        }
    }

    private func send(_ draft: SurveyPaper) {
        action.run {
            guard draft.editable else {
                detailFeedback = CampusFeedback("问卷已截止", .failure)
                return
            }
            let result = try? await api.submit(draft)
            if result == false {
                detailFeedback = CampusFeedback("提交失败，请检查答案", .failure)
                return
            }
            // 重新提交前已经是已提交状态，不能用旧状态推断本次写入成功。
            let latest = try? await api.surveys()
            let confirmed = result == true || (!draft.row.done && latest?.contains {
                $0.task == draft.row.task && $0.done
            } == true)
            guard confirmed else {
                detailFeedback = CampusFeedback("提交结果未确认，请刷新核对", .pending)
                return
            }
            rows = (latest ?? rows ?? []).map { value in
                var row = value
                if row.task == draft.row.task { row.done = true }
                return row
            }
            let title = draft.row.done ? "问卷已重新提交" : "问卷已提交"
            afterDismiss = CampusFeedback(title + (latest == nil ? "，列表刷新失败" : ""))
            paper = nil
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
                ViewThatFits(in: .horizontal) {
                    HStack { dateControls(value) }
                    VStack(alignment: .leading) { dateControls(value) }
                }.buttonStyle(.borderless)
            }
        } else if field.options.isEmpty {
            let hint = field.kind == "2" ? "电话号码" : (["3","4"].contains(field.kind) ? "yyyy-MM-dd" : "请输入")
            TextField(hint, text: Binding(get: { field.answers.first ?? "" }, set: { field.answers = [$0] }))
                .keyboardType(field.kind == "2" ? .phonePad : .default)
                .textFieldStyle(.plain)
                .padding(12)
                .background(Color.accentColor.opacity(0.07), in: RoundedRectangle(cornerRadius: 12))
                .listRowSeparator(.hidden)
        } else {
            ForEach(field.options.indices, id: \.self) { i in
                let option = field.options[i]
                let selected = field.answers.contains(option.0)
                Button {
                    if !field.multi { field.answers = [option.0] }
                    else if selected { field.answers.removeAll { $0 == option.0 } }
                    else { field.answers.append(option.0) }
                } label: {
                    HStack {
                        Text(option.1).multilineTextAlignment(.leading)
                        Spacer()
                        if selected { Image(systemName: "checkmark") }
                    }.frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
                }.buttonStyle(.borderless).foregroundStyle(selected ? Color.white : Color.primary)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                    .listRowBackground(selected ? HUNAUColors.action : Color.clear)
            }
        }
    }

    @ViewBuilder private func dateControls(_ value: String) -> some View {
        DatePicker("日期", selection: Binding(get: { Self.day.date(from: value) ?? Date() },
            set: { field.answers = [Self.day.string(from: $0)] }), displayedComponents: .date)
            .labelsHidden().accessibilityLabel("日期").fixedSize()
        if !field.required { Button("清除日期") { field.answers = [] }.fixedSize() }
    }
}
