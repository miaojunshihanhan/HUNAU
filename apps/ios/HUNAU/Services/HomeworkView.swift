import SwiftUI
import UIKit

struct HomeworkView: View {
    @EnvironmentObject private var study: StudyCenter
    @Environment(\.scenePhase) private var phase
    @State private var tab = 0
    @State private var settings = false
    @State private var selected: TaskSelection?
    private let tabs = Homework.Submission.allCases

    private struct TaskSelection: Identifiable { let id: String }

    var body: some View {
        VStack(spacing: 12) {
            HStack {
                Text("课程作业").font(HUNAUTypography.titleLarge)
                Spacer()
                Button { settings = true } label: { Image(systemName: "bell").frame(width: 44, height: 48) }
                    .accessibilityLabel("作业截止提醒")
                Button { Task { await study.refresh(force: true) } } label: {
                    Image(systemName: "arrow.clockwise").frame(width: 44, height: 48)
                }.disabled(study.busy).accessibilityLabel("刷新作业")
            }
            CampusRecordTabs(folders: tabs.map(\.rawValue), selected: $tab)
            if let error = study.error { Text(error).foregroundStyle(HUNAUColors.failure).font(.footnote) }
            if study.busy { ProgressView() }
            TimelineView(.periodic(from: .now, by: study.preferences.live ? 15 : 60)) { context in
                list(context.date)
            }
        }
        .padding(.horizontal, 16)
        .sheet(isPresented: $settings) { ReminderSettings(course: false, draft: study.preferences) }
        .sheet(item: $selected) { item in
            HomeworkDetail(id: item.id)
        }
        .task { openLink(); await study.refresh(force: true) }
        .onChange(of: study.link) { _ in openLink() }
        .onChange(of: phase) { state in
            if state == .active { Task { await study.refresh(force: true) } }
        }
    }

    private func openLink() {
        guard let url = study.link, url.host == "homework" else { return }
        study.link = nil
        if let id = url.parameter("id") { selected = TaskSelection(id: id) }
    }

    private func list(_ now: Date) -> some View {
        let rows = study.homework.filter { $0.status(now) == tabs[tab] }
            .sorted { ($0.due ?? .distantFuture) < ($1.due ?? .distantFuture) }
        return ScrollView {
            LazyVStack(spacing: 16) {
                if rows.isEmpty && !study.busy && study.error == nil { Text("暂无\(tabs[tab].rawValue)作业") }
                ForEach(rows) { item in
                    Button { selected = TaskSelection(id: item.id) } label: {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack {
                                Text(item.title).font(HUNAUTypography.titleMedium)
                                Spacer()
                                if !study.hasRead(item) { Circle().fill(HUNAUColors.primary).frame(width: 7, height: 7) }
                            }
                            Text(item.course)
                            Text(item.remaining(now)).foregroundStyle(tint(item.window(now)))
                            if let due = item.due { Text("预计截止  \(CampusClock.format(due))").font(.caption) }
                        }.padding().campusGlass()
                    }.buttonStyle(CampusPressStyle())
                }
            }.padding(.vertical, 10)
        }.id(tab).refreshable { await study.refresh(force: true) }
    }

    private func tint(_ window: Int?) -> Color {
        window == 24 ? HUNAUColors.failure : window == 48 ? HUNAUColors.pending : HUNAUColors.onSurface
    }
}

private struct HomeworkDetail: View {
    let id: String
    @EnvironmentObject private var study: StudyCenter
    var body: some View {
        CampusDetailSheet(title: "作业详情") {
            List {
                if let row = study.homework.first(where: { $0.id == id }) {
                    Text(row.title).font(.headline).onAppear { study.markSeen(row) }
                    TimelineView(.periodic(from: .now, by: study.preferences.live ? 15 : 60)) { context in
                        VStack(spacing: 10) {
                            LabeledContent("提交状态", value: row.status(context.date).rawValue)
                            LabeledContent("剩余时间", value: row.remaining(context.date))
                        }
                    }
                    LabeledContent("课程", value: row.course)
                    LabeledContent("预计截止", value: row.due.map { CampusClock.format($0) } ?? "暂未提供")
                    if let url = row.url {
                        Link("前往学习通", destination: url)
                            .buttonStyle(.borderedProminent)
                            .foregroundStyle(Color.white)
                    } else { Text("请在学习通中查看该作业") }
                } else if study.busy { ProgressView() }
                else { Text("暂时找不到这项作业") }
            }
        }
    }
}

struct ReminderSettings: View {
    let course: Bool
    @State var draft: StudyPreferences
    @EnvironmentObject private var study: StudyCenter
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var phase
    @Environment(\.openURL) private var openURL

    var body: some View {
        CampusDetailSheet(title: course ? "上课提醒" : "作业截止提醒", closeTitle: "取消", onConfirm: {
            Task {
                await study.update(draft, request: course ? draft.courses : draft.homework)
                dismiss()
            }
        }) {
            List {
                if course {
                    Section("提醒时间") {
                        Toggle("课前提醒", isOn: $draft.courses)
                        Stepper("提前 \(draft.lead) 分钟", value: $draft.lead, in: 5...60)
                        Button("课程提醒测试") { Task { await study.preview() } }
                    }
                } else {
                    Section("作业截止提醒") {
                        Toggle("课程作业提醒", isOn: $draft.homework)
                        Group {
                            Toggle("提前 48 小时", isOn: $draft.hours48)
                            Toggle("提前 24 小时", isOn: $draft.hours24)
                            Toggle("应用内实时倒计时", isOn: $draft.live)
                        }.disabled(!draft.homework)
                    }
                }
                Section("通知与权限") {
                    if !study.allowed {
                        Text("请允许通知以接收提醒。")
                        Button("允许通知") { Task { await study.permission(request: true) } }
                    }
                    Button("通知设置") {
                        if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
                    }
                    Text("iOS 决定后台刷新时机。打开应用会重新核对提醒，已排定的本地通知可离线送达。").font(.footnote)
                    if let error = study.alertError { Text(error).foregroundStyle(HUNAUColors.failure) }
                }
            }
        }
        .task(id: phase) { await study.permission(request: false) }
    }
}
