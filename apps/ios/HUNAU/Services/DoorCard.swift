import SwiftUI
import Combine
import UIKit
import SwiftSoup
import OSLog

nonisolated enum DoorCardFailure: String, LocalizedError {
    case missingEntry, invalidEntry, missingImage, imageFormat, imageData, imageDecode

    var errorDescription: String? {
        switch self {
        case .missingEntry: return "校园卡主页未返回门禁码入口，请刷新重试"
        case .invalidEntry: return "校园卡主页的门禁码链接无效"
        case .missingImage: return "虚拟卡页面未返回二维码，请刷新重试"
        case .imageFormat: return "门禁码图片格式不受支持"
        case .imageData: return "门禁码图片数据不完整，请刷新重试"
        case .imageDecode: return "无法显示门禁码图片，请刷新重试"
        }
    }

    // Never log URLs, cookies, page contents, cardholder information or QR data.
    private static let logger = Logger(subsystem: "com.campusbox.HUNAU", category: "DoorCard")

    func log(page: CampusPage, cached: Bool) {
        Self.logger.error("DoorCard stage=\(self.rawValue, privacy: .public) cached=\(cached, privacy: .public) http=\(page.response.statusCode, privacy: .public) bytes=\(page.data.count, privacy: .public)")
    }

    static func logDecodeFailure(bytes: Int) {
        logger.error("DoorCard stage=imageDecode bytes=\(bytes, privacy: .public)")
    }
}

nonisolated enum DoorCardHTML {
    static func entry(_ doc: Document, base: URL) throws -> URL {
        for anchor in try doc.select("a[href]") {
            let href = try anchor.attr("href").trimmingCharacters(in: .whitespacesAndNewlines)
            guard href.localizedCaseInsensitiveContains("openVirtualcard") else { continue }
            guard let target = URL(string: href, relativeTo: base)?.absoluteURL else {
                throw DoorCardFailure.invalidEntry
            }
            return target
        }
        throw DoorCardFailure.missingEntry
    }

    static func image(_ doc: Document) throws -> Data {
        let source = try doc.select("img#qrcode").attr("src").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !source.isEmpty else { throw DoorCardFailure.missingImage }
        guard let comma = source.firstIndex(of: ",") else { throw DoorCardFailure.imageFormat }
        let header = source[..<comma].lowercased().filter { !$0.isWhitespace }
        guard header == "data:image/png;base64" else { throw DoorCardFailure.imageFormat }
        var payload = String(source[source.index(after: comma)...].filter { !$0.isWhitespace })
        // Android's Base64.DEFAULT accepts unpadded data. Foundation requires full quartets.
        let remainder = payload.utf8.count % 4
        guard remainder != 1 else { throw DoorCardFailure.imageData }
        if remainder != 0 { payload += String(repeating: "=", count: 4 - remainder) }
        guard let data = Data(base64Encoded: payload),
              data.starts(with: [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]) else {
            throw DoorCardFailure.imageData
        }
        return data
    }
}

nonisolated extension ServiceClient {
    func cardHome() async throws -> CampusPage {
        let loader = CampusPageLoader(session: session, transport: transport, cachePolicy: .reloadIgnoringLocalCacheData)
        let cached = await session.home
        var entry = cached
        if entry == nil {
            let uid = try await self.uid()
            let app = "5f1cdbd2506748a8a1d7cbe737e40d32"
            let target = "http://fin-serv.hunau.edu.cn/homecx/openCXOAuthPage?urltype=1&appId=\(app)&appKey=8VT2Ov83Vv12M8ZC&uid=\(uid)&fidEnc=a915b52ee0aa18ad&mappId=4556968&formid=null"
            entry = URL(string: "https://auth.chaoxing.com/connect/oauth2/authorize?appid=\(app)&redirect_uri=\(target.queryValue)&response_type=code&scope=snsapi_base&state=128516")
        }
        guard let entry else { throw CampusError.invalidURL }
        let home = try await loader.page(start: entry)
        guard home.url.host == CampusEndpoint.cardHost, home.url.parameter("openid")?.isEmpty == false else {
            throw CampusError.sessionExpired
        }
        return home
    }

    func doorCard() async throws -> (Data, CampusCardHolder) {
        let loader = CampusPageLoader(session: session, transport: transport,
                                      cachePolicy: .reloadIgnoringLocalCacheData)
        return try await read {
            for attempt in 0...1 {
                let cached = await session.home
                var lastPage: CampusPage?
                do {
                    let home = try await cardHome()
                    lastPage = home
                    let doc = try SwiftSoup.parse(home.text())
                    let url = try DoorCardHTML.entry(doc, base: home.url)
                    try validate(url, hosts: [CampusEndpoint.cardHost])
                    let page = try await loader.page(start: url, referer: home.url)
                    lastPage = page
                    guard page.url.host == CampusEndpoint.cardHost, page.url.path.localizedCaseInsensitiveContains("openVirtualcard") else {
                        throw CampusError.sessionExpired
                    }
                    let card = try SwiftSoup.parse(page.text())
                    let data = try DoorCardHTML.image(card)
                    let primary = try Self.holder(card)
                    let fallback = try Self.holder(doc)
                    let number = primary.studentNumber ?? fallback.studentNumber ?? session.account
                    guard number == session.account else { throw CampusError.sessionExpired }
                    try Task.checkCancellation()
                    await session.setHome(home.url)
                    return (data, CampusCardHolder(name: primary.name ?? fallback.name, studentNumber: number))
                } catch let failure as DoorCardFailure {
                    if let lastPage { failure.log(page: lastPage, cached: cached != nil) }
                    // A cached home may still return HTTP 200 after its card session expires.
                    // Re-enter card OAuth once, without forcing global CAS login for a parse error.
                    guard cached != nil, attempt == 0 else { throw failure }
                    await session.setHome(nil)
                } catch CampusError.sessionExpired {
                    await session.setHome(nil)
                    if attempt == 1 { throw CampusError.sessionExpired }
                }
            }
            throw CampusError.sessionExpired
        }
    }

    private static func holder(_ doc: Document) throws -> CampusCardHolder {
        if let summary = try doc.select("p.bdb").first()?.text().captures(#"^\s*([^：:]{1,40}?)\s*[:：]\s*([A-Za-z0-9-]{4,32})\s*余额\s*[:：]"#).first {
            return CampusCardHolder(name: summary[1], studentNumber: summary[2])
        }
        try doc.select("td,th,span,label,div,p").after(" ")
        let text = try doc.text()
        return CampusCardHolder(name: text.captures(#"姓\s*名\s*[:：]?\s*([\p{Han}·]{2,32})"#).first?[1],
                                studentNumber: text.captures(#"学\s*号\s*[:：]?\s*([A-Za-z0-9-]{4,32})"#).first?[1])
    }
}

@MainActor final class DoorCardModel: ObservableObject {
    @Published var image: UIImage?
    @Published var holder = CampusCardHolder()
    @Published var error: String?
    @Published var expired = false
    private var expires = ContinuousClock.Instant.now
    private var generation: UInt64?

    func display(_ client: ServiceClient) async {
        while !Task.isCancelled {
            let current = await client.session.generation
            if image == nil || expires <= .now || generation != current {
                image = nil
                expired = false
                error = nil
                do {
                    let (data, owner) = try await client.doorCard()
                    try Task.checkCancellation()
                    guard let value = UIImage(data: data) else {
                        await client.session.setHome(nil)
                        DoorCardFailure.logDecodeFailure(bytes: data.count)
                        throw DoorCardFailure.imageDecode
                    }
                    generation = await client.session.generation
                    expires = .now.advanced(by: .seconds(60))
                    holder = owner
                    image = value
                    await client.session.updateHolder(owner)
                    try? await client.coordinator.saveSession()
                } catch {
                    if !Task.isCancelled {
                        expired = (error as? CampusError) == .sessionExpired
                        self.error = error.localizedDescription
                    }
                    return
                }
            }
            do { try await ContinuousClock().sleep(until: expires) } catch { return }
        }
    }
}

struct DoorCardView: View {
    let client: ServiceClient
    @EnvironmentObject private var environment: HUNAUEnvironment
    @ObservedObject var model: DoorCardModel
    @Environment(\.scenePhase) private var phase
    @State private var reload = UUID()

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                CampusHeader(title: "门禁码", name: model.holder.name, studentNumber: model.holder.studentNumber)
                Color.white.aspectRatio(1, contentMode: .fit).overlay {
                    if let image = model.image, phase == .active {
                        Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                            .padding(16).accessibilityLabel("门禁码").privacySensitive()
                    } else if model.error != nil {
                        Text("门禁码加载失败").foregroundStyle(HUNAUColors.failure)
                    } else { ProgressView() }
                }
                .padding(8).campusGlass().frame(maxWidth: 360)
                if let message = model.error { Text(message).font(.footnote) }
                CampusGlassButton(label: "刷新门禁码", action: {
                    model.image = nil
                    reload = UUID()
                }, enabled: model.image != nil || model.error != nil)
            }
            .padding(.horizontal, 16).padding(.vertical, 24)
        }
        .task(id: reload) { if phase == .active { await model.display(client) } }
        .onChange(of: model.expired) { expired in
            guard expired, environment.session === client.session else { return }
            Task {
                guard environment.session === client.session else { return }
                await environment.signOut()
                environment.present(CampusError.sessionExpired)
            }
        }
        .onChange(of: phase) { _ in reload = UUID() }
    }
}
