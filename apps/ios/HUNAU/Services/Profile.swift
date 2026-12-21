import Foundation
import SwiftUI
import Combine

nonisolated struct ReleaseInfo: Identifiable, Sendable {
    let id = UUID(); let tag, notes: String; let url: URL?
}
nonisolated func compareVersions(_ left: String, _ right: String) throws -> ComparisonResult {
    func parts(_ value: String) throws -> [Int] {
        let raw = value.hasPrefix("v") ? String(value.dropFirst()) : value
        guard raw.range(of: #"^[0-9]+(\.[0-9]+)*$"#, options: .regularExpression) != nil else { throw ServiceMessage("无法识别版本号") }
        return try raw.split(separator: ".").map { guard let n = Int32($0) else { throw ServiceMessage("无法识别版本号") }; return Int(n) }
    }
    let a = try parts(left), b = try parts(right)
    for index in 0..<max(a.count, b.count) {
        let leftPart = index < a.count ? a[index] : 0, rightPart = index < b.count ? b[index] : 0
        if leftPart < rightPart { return .orderedAscending }
        if leftPart > rightPart { return .orderedDescending }
    }
    return .orderedSame
}

@MainActor final class UpdateCenter: ObservableObject {
    static let repository = "https://github.com/miaojunshihanhan/HUNAU"
    let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
    @Published var automatic = true
    @Published var notice: ReleaseInfo?
    @Published var detail: ReleaseInfo?
    @Published var message = ""
    @Published var checking = false

    func enable(_ value: Bool, store: CampusLocalStoreProtocol) {
        automatic = value
        store.setSetting("automatic", value: String(value))
        if !value { notice = nil }
    }
    func check(_ store: CampusLocalStoreProtocol, manual: Bool) async {
        guard !checking else { return }
        if !manual {
            automatic = store.setting("automatic") != "false"
            let now = SchoolDate.millis
            let last = Int64(store.setting("lastAttempt") ?? "") ?? 0
            guard automatic, last > now || last <= now - 86_400_000 else { return }
            store.setSetting("lastAttempt", value: String(now))
        }
        checking = true
        message = ""
        defer { checking = false }
        do {
            let url = URL(string: "https://api.github.com/repos/miaojunshihanhan/HUNAU/releases/latest")!
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 4.5)
            req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
            let (data, response) = try await URLSession.shared.data(for: req)
            let code = (response as? HTTPURLResponse)?.statusCode
            if code == 404 {
                if manual { message = "暂无稳定版本" }
                return
            }
            guard code == 200, let json = try JSONSerialization.jsonObject(with: data) as? CampusJSON else {
                throw CampusError.invalidResponse
            }
            let tag = json.field("tag_name")
            if try compareVersions(tag, version) == .orderedDescending {
                let release = ReleaseInfo(tag: tag, notes: json.field("body"), url: URL(string: Self.repository + "/releases/tag/" + tag.queryValue))
                notice = nil
                if manual { detail = release }
                else if automatic { notice = release }
            } else if manual { message = "已是最新版本" }
        } catch {
            if manual { message = (error as? ServiceMessage)?.message ?? "无法检查更新，请检查网络后重试" }
        }
    }
}

struct UpdatePresentation: ViewModifier {
    @EnvironmentObject private var environment: HUNAUEnvironment
    @StateObject private var updates = UpdateCenter()
    func body(content: Content) -> some View {
        content.environmentObject(updates)
            .task { await updates.check(environment.localStore, manual: false) }
            .overlay(alignment: .bottom) {
                if let release = updates.notice {
                    HStack {
                        Button("检测到新版本 \(release.tag) · 点击查看") {
                            updates.notice = nil
                            updates.detail = release
                        }
                        Button { updates.notice = nil } label: { Image(systemName: "xmark.circle") }
                            .accessibilityLabel("关闭提示")
                    }
                    .padding(18).campusGlass(radius: 32, shadow: true).padding(.bottom, 100)
                    .gesture(DragGesture().onEnded { if $0.translation.height > 24 { updates.notice = nil } })
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .animation(.spring(), value: updates.notice?.id)
            .sheet(item: $updates.detail) { release in
                CampusDetailSheet(title: "新版本 \(release.tag)") {
                    List {
                        Section("发布说明") {
                            Text((try? AttributedString(markdown: release.notes, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(release.notes))
                        }
                        Section {
                            Text("请在发布页查看 iOS 分发链接。安卓 APK 无法在 iOS 上安装。").font(.footnote)
                            if let url = release.url { Link("打开发布页面", destination: url) }
                            Button("关闭启动提醒") {
                                updates.enable(false, store: environment.localStore)
                                updates.detail = nil
                            }
                        }
                    }
                }
            }
    }
}

struct UpdateSettings: View {
    @EnvironmentObject private var updates: UpdateCenter
    @EnvironmentObject private var environment: HUNAUEnvironment
    var body: some View {
        Toggle("启动时检查更新", isOn: Binding(get: { updates.automatic }, set: {
            updates.enable($0, store: environment.localStore)
        })).frame(minHeight: 52)
        Button {
            Task { await updates.check(environment.localStore, manual: true) }
        } label: {
            LabeledContent(updates.checking ? "正在检查…" : "立即检查更新", value: updates.version)
                .frame(minHeight: 52)
        }.disabled(updates.checking)
        if !updates.message.isEmpty { Text(updates.message).font(.footnote) }
        Link("发布记录", destination: URL(string: UpdateCenter.repository + "/releases")!).frame(minHeight: 44)
    }
}
