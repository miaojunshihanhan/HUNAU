import Foundation
import SwiftUI
import Combine

nonisolated struct ReleaseInfo: Identifiable, Sendable {
    let id = UUID(); let tag, notes: String; let url: URL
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

nonisolated enum IOSReleases {
    private struct Asset: Decodable {
        let name, state: String
        let size: Int64
    }
    private struct Entry: Decodable {
        let tag_name: String
        let body: String?
        let draft, prerelease: Bool
        let assets: [Asset]
    }

    static func latest(load: @Sendable (Int) async throws -> (Data, Bool)) async throws -> ReleaseInfo? {
        var best: ReleaseInfo?
        var page = 1
        while true {
            let (data, hasNext) = try await load(page)
            for entry in try JSONDecoder().decode([Entry].self, from: data) {
                let tag = entry.tag_name
                guard !entry.draft, !entry.prerelease, tag.hasPrefix("v"),
                      (try? compareVersions(tag, best?.tag ?? "0")) == .orderedDescending else { continue }
                let names = entry.assets.filter {
                    $0.state == "uploaded" && $0.size > 0 && $0.name.lowercased().hasSuffix(".ipa") &&
                    $0.name.rangeOfCharacter(from: .controlCharacters.union(CharacterSet(charactersIn: "/\\"))) == nil
                }.map(\.name)
                let expected = "HUNAU-release-ver\(tag.dropFirst()).ipa"
                guard let name = names.first(where: { $0.caseInsensitiveCompare(expected) == .orderedSame }) ?? names.first,
                      let encoded = name.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "%?#"))),
                      let url = URL(string: "https://pub-fa8bbfa567f84511852b04303cdd9540.r2.dev/HUNAU_releases/" + encoded)
                else { continue }
                best = ReleaseInfo(tag: tag, notes: entry.body ?? "", url: url)
            }
            if !hasNext { return best }
            page += 1
        }
    }

    static func fetch(_ page: Int) async throws -> (Data, Bool) {
        let url = URL(string: "https://api.github.com/repos/miaojunshihanhan/HUNAU/releases?per_page=100&page=\(page)")!
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 4.5)
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200 else { throw CampusError.invalidResponse }
        return (data, http.value(forHTTPHeaderField: "Link")?.contains("rel=\"next\"") == true)
    }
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
            guard let release = try await IOSReleases.latest(load: IOSReleases.fetch) else {
                if manual { message = "暂无 iOS 正式版本" }
                return
            }
            if try compareVersions(release.tag, version) == .orderedDescending {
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
                            Link("下载 IPA 安装包", destination: release.url)
                            ShareLink(item: release.url) { Label("分享下载链接", systemImage: "square.and.arrow.up") }
                            Text("下载后需使用支持 IPA 的签名工具安装，无法直接在浏览器中安装。").font(.footnote)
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
