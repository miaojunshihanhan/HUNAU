import SwiftUI
import UIKit

struct NoticeView: View {
    let client: ServiceClient
    let homework: () -> Void
    let survey: (String) -> Void
    @State private var pendingSurvey: String?
    @State private var pendingHomework = false
    private let year = CampusClock.calendar.component(.year, from: Date())
    @State private var tab = 0
    @State private var feed = NoticeFeed()
    @State private var selected: Notice?
    @State private var busy = false
    @State private var error: String?
    @State private var retryMore = false

    private var visible: [Notice] { feed.rows.filter { tab == 0 || $0.read == (tab == 2) } }

    @State private var listFeedback: CampusFeedback?
    var body: some View {
        VStack(spacing: 10) {
            ServiceTopBar(title: "学习通知") {
                Button { Task { await load(more: error != nil && retryMore) } } label: {
                    Image(systemName: "arrow.clockwise").frame(width: 44, height: 48)
                }.disabled(busy).accessibilityLabel("刷新学习通知")
            }
            CampusRecordTabs(folders: ["全部通知","未读","已读"], selected: $tab)
            ScrollView {
                LazyVStack(spacing: 16) {
                    ForEach(visible) { notice in
                        Button { selected = notice } label: {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    if !notice.read { Circle().fill(HUNAUColors.primary).frame(width: 8, height: 8) }
                                    Text(notice.title).font(HUNAUTypography.titleMedium).lineLimit(2)
                                    Spacer()
                                }
                                if !notice.body.isEmpty { Text(notice.body).lineLimit(3) }
                                HStack {
                                    Text(notice.sender)
                                    Spacer()
                                    Text(notice.time)
                                }.font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
                            }.multilineTextAlignment(.leading).padding().campusGlass()
                        }.buttonStyle(CampusPressStyle())
                    }
                    if busy { ProgressView() }
                    else if error != nil {
                        Button("重试") { Task { await load(more: retryMore) } }
                    } else {
                        if !visible.isEmpty && !feed.cursor.isEmpty {
                            CampusGlassButton(label: "加载更多", action: { Task { await load(more: true) } })
                        }
                    }
                }.padding(.vertical, 12)
            }.recordEmpty(visible.isEmpty && !busy && error == nil, "bell", "暂无通知").id(tab).refreshable { await load() }
        }
        .padding(.horizontal, 16)
        .onChange(of: error) { value in
            if let value { listFeedback = CampusFeedback(value,.failure) }
        }
        .campusFeedback($listFeedback)
        .task(id: year) {
            feed = NoticeFeed()
            await load()
        }
        .sheet(item: $selected, onDismiss: {
            if let title = pendingSurvey {
                pendingSurvey = nil
                survey(title)
            } else if pendingHomework {
                pendingHomework = false
                homework()
            }
        }) { row in
            NoticeDetail(client: client, original: row, homework: {
                pendingHomework = true
                selected = nil
            }, survey: { title in
                pendingSurvey = title
                selected = nil
            }) { feed.mark(row.id) }
        }
    }

    private func load(more: Bool = false) async {
        guard !busy else { return }
        busy = true
        error = nil
        retryMore = more
        defer { busy = false }
        do {
            let page = try await client.notices(year: year, cursor: more ? feed.cursor : "")
            try Task.checkCancellation()
            feed.apply(page, more: more)
        } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
    }
}

private struct NoticeDetail: View {
    let client: ServiceClient
    let original: Notice
    let homework: () -> Void
    @State private var feedback: CampusFeedback?
    let survey: (String) -> Void
    let marked: () -> Void
    @State private var detail: Notice?
    @State private var failed = false
    @State private var syncing = false
    @State private var readFailed = false
    @State private var retry = 0

    var body: some View {
        CampusDetailSheet(title: "通知详情") {
            List {
                Text(detail?.title ?? original.title).font(.headline)
                if let row = detail {
                    LabeledContent("发送人", value: row.sender.or("—"))
                    LabeledContent("发送时间", value: row.time.or("—"))
                    Section("正文") {
                        Text(row.body.isEmpty ? AttributedString("暂无正文") : row.formatted).textSelection(.enabled).lineSpacing(5)
                    }
                    if !row.resources.isEmpty {
                        Section("相关附件与链接") {
                            ForEach(row.resources) { resource in
                                if resource.homework {
                                    Button("前往课程作业", action: homework)
                                } else if resource.file || resource.image {
                                    Button { Task { await openStudyApp(row) } } label: {
                                        Label(resource.name, systemImage: resource.image ? "photo" : "doc")
                                    }
                                } else if row.opensSurvey(resource) || original.opensSurvey(resource) {
                                    Button { survey(row.survey ? row.title : original.title) } label: {
                                        Label(resource.name, systemImage: "link")
                                    }
                                } else {
                                    Link(destination: resource.id) { Label(resource.name, systemImage: "link") }
                                }
                            }
                        }
                    }
                    if readFailed {
                        Text("已读同步失败").foregroundStyle(HUNAUColors.failure)
                        Button("重试同步") { Task { await mark(row) } }.disabled(syncing)
                    }
                } else if failed {
                    Text("通知详情加载失败，请重试")
                    Button("重试") { retry += 1 }
                } else { ProgressView() }
            }
        }
        .campusFeedback($feedback, alignment: .top)
        .task(id: retry) {
            failed = false
            do {
                let row = try await client.detail(original)
                try Task.checkCancellation()
                detail = row
                await mark(row)
            } catch { failed = true }
        }
    }

    private func openStudyApp(_ row: Notice) async {
        // 限定通用链接由已安装的应用处理，避免失败时打开 Safari。
        if let link = row.studyLink,
           await UIApplication.shared.open(link, options: [.universalLinksOnly: true]) { return }
        if let home = URL(string: "chaoxings://"), await UIApplication.shared.open(home, options: [:]) { return }
        feedback = CampusFeedback("无法打开学习通，请检查是否已安装并启用", .failure)
    }

    private func mark(_ row: Notice) async {
        guard !row.read, !syncing else { return }
        syncing = true
        defer { syncing = false }
        do {
            try await client.markRead(row.code)
            readFailed = false
            detail?.read = true
            marked()
        } catch { readFailed = true }
    }
}
