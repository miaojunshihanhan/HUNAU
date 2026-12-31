import Foundation

nonisolated struct StudentClient: Sendable {
    let client: ServiceClient
    static let root = "https://xgxt.hunau.edu.cn/"
    let page: String
    private let host = "xgxt.hunau.edu.cn"

    init(client: ServiceClient, page: String) {
        self.client = client
        self.page = page
    }

    func read(_ url: URL, report: Bool = false, referer: String? = nil) async throws -> CampusPage {
        try await client.read {
            let revision = await client.session.studentRevision
            for attempt in 0...1 {
                do {
                    var headers = ["Referer":referer ?? page]
                    if !report { headers["X-Requested-With"] = "XMLHttpRequest"; headers["Accept"] = "*/*" }
                    let data = try await client.request(url, hosts: [host], headers: headers)
                    let head = String(decoding: data.data.prefix(2048), as: UTF8.self).serviceTrim
                    if head.hasPrefix("<") || head.contains("cas/login") || head.contains("统一身份认证") || head.contains("请重新登录") || head.contains("未登录") {
                        throw CampusError.sessionExpired
                    }
                    return data
                } catch CampusError.sessionExpired {
                    guard attempt == 0 else { throw CampusError.sessionExpired }
                    try await client.session.recoverStudent(revision) {
                        let cas = URL(string: "https://\(CampusEndpoint.ssoHost)/cas/login?service=\(Self.root.queryValue)")!
                        let login = try await CampusPageLoader(session: client.session, transport: client.transport).page(start: cas)
                        guard login.url.host == host else { throw CampusError.sessionExpired }
                    }
                }
            }
            throw CampusError.sessionExpired
        }
    }

    func endpoint(_ path: String, _ query: String = "") throws -> URL {
        let tail = query.isEmpty ? "" : query + "&"
        guard let url = URL(string: Self.root + "content/" + path + "?" + tail + "_t_s_=\(SchoolDate.millis)") else {
            throw CampusError.invalidURL
        }
        return url
    }

}
