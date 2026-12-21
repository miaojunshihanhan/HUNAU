import SwiftUI
import UIKit

// Attachment hosts receive the same UA as the notice API, but no campus cookies.
private struct NoticeImage: View {
    let url: URL
    @State private var image: UIImage?
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        return URLSession(configuration: configuration)
    }()

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit().frame(maxHeight: 300)
            } else {
                Color.clear.frame(height: 0)
            }
        }
        .task(id: url) {
            image = nil
            var request = URLRequest(url: url)
            request.setValue(CampusHTTPDefaults.userAgent, forHTTPHeaderField: "User-Agent")
            guard let (data, response) = try? await Self.session.data(for: request),
                  let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  !Task.isCancelled else { return }
            image = UIImage(data: data)
        }
    }
}

struct NoticeView: View {
    let client: ServiceClient
    private let current = CampusClock.calendar.component(.year, from: Date())
    @State private var year = CampusClock.calendar.component(.year, from: Date())
    @State private var tab = 0
    @State private var feed = NoticeFeed()
    @State private var selected: Notice?
    @State private var busy = false
    @State private var error: String?
    @State private var retryMore = false

    private var visible: [Notice] { feed.rows.filter { tab == 0 || $0.read == (tab == 2) } }

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                Text("学习通知").font(HUNAUTypography.titleLarge)
                Spacer()
                Picker("年份", selection: $year) {
                    ForEach((2000...current).reversed(), id: \.self) { value in Text(String(value)).tag(value) }
                }
                Button { Task { await load(more: error != nil && retryMore) } } label: {
                    Image(systemName: "arrow.clockwise").frame(width: 44, height: 48)
                }.accessibilityLabel("刷新学习通知")
            }.disabled(busy)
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
                    else if let error {
                        Text(error).foregroundStyle(HUNAUColors.failure)
                        Button("重试") { Task { await load(more: retryMore) } }
                    } else {
                        if visible.isEmpty { Text(feed.cursor.isEmpty ? "暂无符合条件的通知" : "已加载的通知中没有匹配项") }
                        if !feed.cursor.isEmpty {
                            CampusGlassButton(label: "加载更多", action: { Task { await load(more: true) } })
                        }
                    }
                }.padding(.vertical, 12)
            }.id(tab).refreshable { await load() }
        }
        .padding(.horizontal, 16)
        .task(id: year) {
            feed = NoticeFeed()
            await load()
        }
        .sheet(item: $selected) { row in
            NoticeDetail(client: client, original: row) { feed.mark(row.id) }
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
                        Text(verbatim: row.body.or("暂无正文")).textSelection(.enabled).lineSpacing(5)
                    }
                    if !row.resources.isEmpty {
                        Section("相关附件与链接") {
                            ForEach(row.resources) { resource in
                                Link(destination: resource.id) {
                                    VStack(alignment: .leading) {
                                        if resource.image && resource.id.scheme == "https" {
                                            NoticeImage(url: resource.id)
                                        }
                                        Label(resource.name, systemImage: resource.image ? "photo" : "link")
                                            .foregroundStyle(HUNAUColors.primary)
                                    }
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
