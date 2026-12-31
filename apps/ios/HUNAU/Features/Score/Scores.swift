import Foundation
import SwiftSoup

nonisolated struct Grade: Identifiable, Sendable {
    let id = UUID()
    let fields: [String: String]
    var name: String { fields["课程名称"] ?? "未知课程" }
    var score: String { fields["成绩"] ?? "暂无" }
    var term: String { fields["开课学期"] ?? "学期未知" }
    var usual: String? { fields["平时成绩"] ?? fields["平时分"] ?? fields["平时"] }
    var final: String? { fields["期末成绩"] ?? fields["期末分"] ?? fields["期末"] }
    var points: String? { fields["绩点"] ?? fields["课程绩点"] }
    var failed: Bool {
        ["不及格","不合格","未通过"].contains(score) || (Double(score).map { $0 < 60 } ?? false)
    }

    static func credits(_ rows: [Self]) -> String {
        var sum = Decimal.zero
        for row in rows {
            guard let raw = row.fields["学分"], !raw.captures(#"^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$"#).isEmpty,
                  let credit = Decimal(string: raw, locale: Locale(identifier: "en_US_POSIX")) else { return "暂无" }
            sum += credit
        }
        return NSDecimalNumber(decimal: sum).stringValue
    }
}

nonisolated struct LevelExam: Identifiable, Sendable {
    let id = UUID()
    let name: String
    let date: String
    let details: [String: String]
    var passed: Bool? {
        let title = name.replacingOccurrences(of: " ", with: "")
        guard ["四级", "六级"].contains(title) || !title.captures(#"(?i)英语[四六46]级|CET-?[46](?!\d)"#).isEmpty,
              let raw = details["总分"], let score = Double(raw), score.isFinite else { return nil }
        return score >= 425
    }
}

nonisolated struct Transcript: Sendable {
    let grades: [Grade]
    let summary: [String: String]

    private static func table(_ doc: Document) throws -> [[String]] {
        guard let table = try doc.getElementById("dataList") else { throw CampusError.sessionExpired }
        return try table.select("tr").array().map { row in
            try row.children().array().map { try $0.text().trimmingCharacters(in: .whitespacesAndNewlines) }
        }
    }

    static func parse(_ html: String) throws -> Self {
        let doc = try SwiftSoup.parse(html)
        let rows = try table(doc)
        let header = (rows.first ?? []).map { String($0.filter { !$0.isWhitespace }) }
        guard let name = header.firstIndex(of: "课程名称"), let score = header.firstIndex(of: "成绩"),
              header.contains("开课学期") else { throw CampusError.invalidResponse }
        var grades = [Grade]()
        var empty = false
        for cells in rows.dropFirst() where !cells.isEmpty {
            if cells.count == 1 && cells[0].contains("暂无") { empty = true; continue }
            guard cells.count > max(score, name), !cells[name].isEmpty else { throw CampusError.invalidResponse }
            var fields = [String: String]()
            for (key, value) in zip(header, cells) where !key.isEmpty && key != "序号" && !value.isEmpty {
                fields[key] = value
            }
            grades.append(Grade(fields: fields))
        }
        let text = try doc.text()
        var summary = [String: String]()
        for label in ["所修门数","所修总学分","平均学分绩点","平均成绩"] {
            summary[label] = text.captures(label + #"\s*[:：]\s*(\d+(?:\.\d+)?)"#).first?[1]
        }
        guard !grades.isEmpty || empty || summary["所修门数"] == "0" else { throw CampusError.invalidResponse }
        return Transcript(grades: grades, summary: summary)
    }

    static func exams(_ html: String) throws -> [LevelExam] {
        let rows = try table(SwiftSoup.parse(html))
        func base(_ text: String) -> String {
            String(text.prefix { $0 != "(" && $0 != "（" }).trimmingCharacters(in: .whitespaces)
        }
        let scores = ["笔试","机试","总成绩"]
        guard rows.count >= 2, rows[0].map(base) == ["序号","考级课程","分数类成绩","等级类成绩","考级时间"],
              rows[1] == scores + scores else { throw CampusError.invalidResponse }
        var result = [LevelExam]()
        for cells in rows.dropFirst(2) where !cells.isEmpty {
            if cells.count == 1 && ["暂无","无数据","没有"].contains(where: { cells[0].contains($0) }) { continue }
            guard cells.count == 9, !cells[1].isEmpty else { throw CampusError.invalidResponse }
            let title = base(cells[1])
            let name = ["\(title)（\(title)）","\(title)(\(title))"].contains(cells[1]) ? title : cells[1]
            let labels = ["笔试分数","机试分数","总分","笔试等级","机试等级","总评等级"]
            let details = Dictionary(uniqueKeysWithValues: zip(labels, cells[2...7]).filter { !$0.1.isEmpty })
            result.append(LevelExam(name: name, date: cells[8], details: details))
        }
        return result.sorted { $0.date > $1.date }
    }
}

nonisolated struct DesktopScores: Sendable {
    let client: ServiceClient
    private let vpn = "https://webvpn.hunau.edu.cn"
    private let cas = "https://sso.hunau.edu.cn/cas/login"
    private var campus: String { vpn + "/http/77777776706e6973746865626573742117075065b065b1ed23b25545bb868160e0/jsxsd" }

    private func visit(_ address: String, form: String? = nil) async throws -> CampusPage {
        guard var url = URL(string: address) else { throw CampusError.invalidURL }
        for _ in 0..<10 {
            guard url.host != CampusEndpoint.ssoHost || url.path == "/cas/login" else { throw CampusError.disallowedRedirect }
            var headers = [String: String]()
            if form != nil {
                headers["Origin"] = vpn
                headers["Referer"] = campus + "/kscj/cjcx_query"
            }
            let page = try await client.request(url, hosts: ["webvpn.hunau.edu.cn", CampusEndpoint.ssoHost],
                                                headers: headers, form: form, timeout: 30, redirects: form == nil)
            guard let next = try page.redirect() else { return page }
            if next.scheme == "http", next.host == "jwxt.hunau.edu.cn", next.path == "/jsxsd/sso.jsp",
               next.user == nil, next.password == nil, next.port == nil || next.port == 80 {
                var proxy = URLComponents(string: campus + "/sso.jsp")!
                proxy.percentEncodedQuery = URLComponents(url: next, resolvingAgainstBaseURL: false)?.percentEncodedQuery
                guard let callback = proxy.url else { throw CampusError.invalidURL }
                url = callback
            } else { url = next }
        }
        throw CampusError.sessionExpired
    }

    private func hasTicket(for address: String) async -> Bool {
        let cookies = await client.session.snapshot().cookies
        return cookies.contains { $0.name == "wengine_vpn_ticketwebvpn_hunau_edu_cn" && $0.matches(URL(string: address)!) }
    }

    // 预认证只到达教务首页，已有票据时不重复授权，不请求成绩。
    func prepare() async throws {
        if await hasTicket(for: campus + "/kscj/cjcx_list") { return }
        try Task.checkCancellation()
        try await authorize()
    }

    private func authorize() async throws {
        await client.session.clearDesktopCookies()
        let entry = try await visit(vpn + "/login").url
        if entry.path.hasSuffix("/cas/login") || entry.path == "/login" {
            let target = (vpn + "/login?cas_login=true").queryValue
            let portal = try await visit(cas + "?service=" + target).url
            guard portal.host == "webvpn.hunau.edu.cn", !portal.path.hasSuffix("/cas/login") else {
                throw CampusError.sessionExpired
            }
        }
        let proxy = vpn + "/https/77777776706e697374686562657374210e03473ff678aae237e91e44aaddcc6d/cas/login"
        let target = "?service=" + "http://jwxt.hunau.edu.cn/jsxsd/sso.jsp".queryValue
        for endpoint in [proxy, cas] {
            do {
                let page = try await visit(endpoint + target)
                if page.url.absoluteString.hasPrefix(campus + "/framework/xsMain") { return }
            } catch CampusError.sessionExpired { continue }
        }
        throw CampusError.sessionExpired
    }

    private func load<T: Sendable>(_ path: String, form: String? = nil,
                                   parse: @escaping @Sendable (String) throws -> T) async throws -> T {
        let address = campus + "/kscj/" + path
        return try await client.read {
            try Task.checkCancellation()
            if await hasTicket(for: address) {
                do { return try parse(await visit(address, form: form).text()) }
                catch CampusError.sessionExpired { /* Refresh the proxy ticket below. */ }
            }
            try await authorize()
            return try parse(await visit(address, form: form).text())
        }
    }

    func courses() async throws -> Transcript {
        try await load("cjcx_list", form: "kksj=&kcxz=&kcmc=&xsfs=all", parse: Transcript.parse)
    }
    func exams() async throws -> [LevelExam] { try await load("djkscj_list", parse: Transcript.exams) }
}

nonisolated struct Semester: Identifiable, Sendable {
    let id: String
    let name: String
    var current = false
}

nonisolated extension AcademicGateway {
    func semesters() async throws -> [Semester] {
        try await client.read {
            let data = try await post("semesterList", token: token())
            var seen = Set<String>()
            return data.compactMap { row -> Semester? in
                let id = row.field("semesterId")
                guard !id.isEmpty, seen.insert(id).inserted else { return nil }
                return Semester(id: id, name: row.field("semesterName").or(id), current: row.field("isdqxq") == "1")
            }.sorted { $0.id > $1.id }
        }
    }

    func grades(_ semester: String) async throws -> [Grade] {
        try await client.read {
            let data = try await post("student/termGPA?semester=\(semester.queryValue)&type=1", token: token())
            guard let raw = data.first?["achievement"], !(raw is NSNull) else { return [] }
            guard let rows = raw as? [CampusJSON] else { throw CampusError.invalidResponse }
            return rows.map { row in
                Grade(fields: [
                    "课程名称": row.field("courseName"), "成绩": row.field("fraction"), "学分": row.field("credit"),
                    "课程编号": row.field("kcbh"), "课程性质": row.field("courseNature"), "课程属性": row.field("curriculumAttributes"),
                    "考试性质": row.field("examinationNature"), "平时成绩": row.field("usualScore","pscj","平时成绩"),
                    "期末成绩": row.field("finalScore","qmcj","期末成绩"), "绩点": row.field("gradePoint","jd","绩点")
                ].filter { !$0.value.isEmpty })
            }
        }
    }
}
