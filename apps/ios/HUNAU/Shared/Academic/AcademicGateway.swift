import Foundation

nonisolated struct AcademicGateway: Sendable {
    let client: ServiceClient
    private let host = "ydjwxt.hunau.edu.cn"

    func token() async throws -> String {
        let uid = try await client.uid()
        let app = "ccf57937af7e40dcbdef0523e05e5ddd"
        let callback = "https://\(host)/njwhd/login/oauth2?appId=\(app)&appKey=1D13d6neUcz6c20f&uid=\(uid)&fidEnc=a915b52ee0aa18ad&mappId=6127153&formid="
        let hosts: Set<String> = [host, CampusEndpoint.ssoHost, CampusEndpoint.portalHost, "auth.chaoxing.com",
                                  "passport2.chaoxing.com", "passport2-api.chaoxing.com"]
        var url = URL(string: "https://auth.chaoxing.com/connect/oauth2/authorize?appid=\(app)&redirect_uri=\(callback.queryValue)&response_type=code&scope=snsapi_base&state=128516")!
        var previous: URL?
        for _ in 0..<12 {
            try client.validate(url, hosts: hosts)
            if url.host == host {
                let fragment = URLComponents(url: url, resolvingAgainstBaseURL: false)?.percentEncodedFragment ?? ""
                let query = fragment.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
                let nested = query.count == 2 ? URL(string: "https://\(host)/?\(query[1])")?.parameter("token") : nil
                if let token = url.parameter("token") ?? nested, !token.isEmpty { return token }
            }
            var headers = [String: String]()
            if let previous {
                headers["Referer"] = previous.host == url.host ? previous.absoluteString : "https://\(previous.host!)/"
            }
            let page = try await client.request(url, hosts: hosts, headers: headers, redirects: true)
            if let next = try page.redirect() {
                previous = url
                url = next
            } else if url.host == host,
                      let match = page.text().captures(#"(?i)["']?token["']?\s*[:=,]\s*["']([A-Za-z0-9._-]{16,})["']"#).first {
                return match[1]
            } else { throw CampusError.sessionExpired }
        }
        throw CampusError.redirectLimit
    }

    func post(_ path: String, token: String) async throws -> [CampusJSON] {
        let origin = "https://\(host)"
        guard let url = URL(string: "\(origin)/njwhd/\(path)") else { throw CampusError.invalidURL }
        let page = try await client.request(url, hosts: [host], headers: [
            "token": token, "Origin": origin, "Referer": origin + "/hnnydx/",
            "Accept": "application/json, text/plain, */*", "Content-Type": "application/json"
        ], form: "")
        let json = try page.text().object()
        if json.field("code") != "1" {
            let message = json.field("Msg", "msg").lowercased()
            if ["401","403","-1","0"].contains(json.field("code")) ||
                ["token","登录","失效"].contains(where: { message.contains($0) }) { throw CampusError.sessionExpired }
            throw CampusError.invalidResponse
        }
        if json["data"] is NSNull { return [] }
        guard let data = json["data"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        return data
    }

    func term(progress: @escaping @MainActor @Sendable (Int) -> Void) async throws -> CoursePlan {
        try await client.read {
            let token = try await self.token()
            let first = try await self.fetch(1, token: token)
            guard let start = first.start else { throw CampusError.decoding(reason: "无法确定本学期第一周的日期") }
            await progress(1)
            var weeks = Array(repeating: [Lesson](), count: 20)
            weeks[0] = first.rows
            try await withThrowingTaskGroup(of: Week.self) { group in
                for number in 2...5 { group.addTask { try await self.fetch(number, token: token) } }
                var completed = 1
                for try await week in group {
                    weeks[week.number - 1] = week.rows
                    completed += 1
                    await progress(completed)
                    let next = completed + 4
                    if next <= 20 { group.addTask { try await self.fetch(next, token: token) } }
                }
            }
            return try CoursePlan.academic(start: start, weeks: weeks)
        }
    }

    private struct Week: Sendable {
        let number: Int
        let start: Date?
        let rows: [Lesson]
    }

    private func fetch(_ week: Int, token: String) async throws -> Week {
        let result = try await post("student/curriculum?week=\(week)&kbjcmsid=", token: token)
        guard let data = result.first, let courses = data["courses"] as? [CampusJSON] else {
            throw CampusError.decoding(reason: "第 \(week) 周教务数据异常，请重试")
        }
        var start: Date?
        if week == 1, let date = (data["date"] as? [CampusJSON])?.first,
           let day = CampusClock.date(date.field("mxrq")), (1...20).contains(date.integer("zc")),
           (CampusClock.calendar.component(.weekday, from: day) + 5) % 7 + 1 == date.integer("xqid") {
            start = CampusClock.days(1 - date.integer("xqid") - 7 * (date.integer("zc") - 1), from: day)
        }
        let rows = try courses.compactMap { row -> Lesson? in
            let name = row.field("courseName")
            if name.isEmpty { return nil }
            let encoded = String(row.field("classTime").dropFirst())
            let nodes: [String]
            if !encoded.captures("^(?:[0-9]{2})+$").isEmpty {
                nodes = encoded.captures("[0-9]{2}").map { $0[0] }
            } else {
                nodes = row.field("weekNoteDetail").components(separatedBy: ",").map {
                    String($0.trimmingCharacters(in: .whitespaces).suffix(2))
                }
            }
            let node = Int(nodes.first ?? "") ?? 0
            let count = min(51, max(0, row.integer("coursesNote")))
            let end = max(Int(nodes.last ?? "") ?? 0, node + count - 1)
            let day = Int(row.field("weekDay")) ?? -1
            let lesson = Lesson(name: name, room: row.field("classroomName"), teacher: row.field("teacherName"),
                                day: day == 0 ? 7 : day, node: node, length: end - node + 1)
            guard lesson.valid else { throw CampusError.decoding(reason: "第 \(week) 周课程节次异常") }
            return lesson
        }
        return Week(number: week, start: start, rows: rows)
    }
}

nonisolated extension CoursePlan {
    static func academic(start: Date, weeks: [[Lesson]]) throws -> CoursePlan {
        var indices = [Lesson: Int]()
        var result = [Lesson]()
        for (index, week) in weeks.enumerated() {
            for lesson in week {
                if let i = indices[lesson], result[i].last >= index {
                    result[i].last = index + 1
                } else {
                    var copy = lesson
                    copy.first = index + 1
                    copy.last = index + 1
                    indices[lesson] = result.count
                    result.append(copy)
                }
            }
        }
        guard !result.isEmpty else { throw CampusError.decoding(reason: "本学期未查询到课程") }
        return CoursePlan(name: "教务课表", start: start, weeks: weeks.count, lessons: result)
    }

    static func wakeUp(_ source: String) throws -> CoursePlan {
        let lines = source.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        guard source.utf8.count <= 2_000_000, lines.count >= 5 else { throw CampusError.invalidResponse }
        let meta = try lines[2].object()
        guard let start = CampusClock.date(meta.field("startDate")), (1...100).contains(meta.integer("maxWeek")),
              let names = try JSONSerialization.jsonObject(with: Data(lines[3].utf8)) as? [CampusJSON],
              let entries = try JSONSerialization.jsonObject(with: Data(lines[4].utf8)) as? [CampusJSON] else {
            throw CampusError.invalidResponse
        }
        var titles = [Int: String]()
        for row in names {
            guard let id = Int(row.field("id")) else { throw CampusError.invalidResponse }
            titles[id] = row.field("courseName")
        }
        let lessons = try entries.map { row in
            guard let id = Int(row.field("id")), let name = titles[id] else { throw CampusError.invalidResponse }
            let lesson = Lesson(name: name, room: row.field("room"), teacher: row.field("teacher"), day: row.integer("day"),
                                node: row.integer("startNode"), length: row.integer("step"), first: row.integer("startWeek"),
                                last: row.integer("endWeek"), type: row.integer("type"))
            guard lesson.valid else { throw CampusError.invalidResponse }
            return lesson
        }
        return CoursePlan(name: meta.field("tableName"), start: start, weeks: meta.integer("maxWeek"), lessons: lessons)
    }

    static func cached(_ cache: CampusScheduleCache?) -> CoursePlan? {
        guard let source = cache?.value else { return nil }
        if let plan = try? JSONDecoder().decode(Self.self, from: Data(source.utf8)),
           (1...100).contains(plan.weeks), plan.lessons.allSatisfy(\.valid) { return plan }
        return try? wakeUp(source)
    }
}
