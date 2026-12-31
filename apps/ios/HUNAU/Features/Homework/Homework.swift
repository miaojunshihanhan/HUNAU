import Foundation
import SwiftSoup

nonisolated struct Homework: Codable, Identifiable, Sendable {
    enum Submission: String, Codable, CaseIterable, Sendable {
        case pending = "待提交", done = "已完成", closed = "已截止"
    }
    let id: String
    let course: String
    let title: String
    let state: Submission
    var due: Date?
    let raw: String
    let url: URL?

    func status(_ now: Date) -> Submission {
        if state == .pending, let due, due <= now { return .closed }
        return state
    }
    func window(_ now: Date) -> Int? {
        guard status(now) == .pending, let due else { return nil }
        let hours = due.timeIntervalSince(now) / 3600
        return hours <= 24 ? 24 : hours <= 48 ? 48 : nil
    }
    func stabilize(_ old: Homework?) -> Self {
        var row = self
        if let previous = old?.due, let due, abs(previous.timeIntervalSince(due)) < 60 { row.due = previous }
        return row
    }
    func remaining(_ now: Date) -> String {
        guard status(now) == .pending else { return status(now).rawValue }
        guard let due else { return raw.or("剩余时间未知") }
        let minutes = Int(ceil(due.timeIntervalSince(now) / 60))
        return "剩余" + (minutes >= 60 ? "\(minutes / 60) 小时 " : "") + "\(minutes % 60) 分钟"
    }

    static let base = "https://mooc1-api.chaoxing.com/mooc-ans/work/"
    static func taskURL(_ data: String) -> URL? {
        guard let url = URL(string: data, relativeTo: data.hasPrefix("/") ? URL(string: base) : nil)?.absoluteURL,
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.user == nil, url.password == nil else { return nil }
        if let task = url.parameter("taskrefId"), let course = url.parameter("courseId"), let group = url.parameter("clazzId") {
            return URL(string: base + "phone/task-work?taskrefId=\(task.queryValue)&courseId=\(course.queryValue)&classId=\(group.queryValue)&ut=s")
        }
        return url.scheme == "https" && url.host?.lowercased().hasSuffix(".chaoxing.com") == true ? url : nil
    }

    static func parse(_ html: String, now: Date) throws -> [Homework] {
        let doc = try SwiftSoup.parse(html)
        let items = try doc.select("li[onclick^=goTask]").array()
        if items.isEmpty {
            let text = try doc.text()
            if try doc.select("input[type=password]").first() != nil || text.contains("登录") || html.contains("passport2.chaoxing.com") {
                throw CampusError.sessionExpired
            }
            if !text.captures("暂无.{0,8}作业|没有.{0,8}作业|暂无数据").isEmpty { return [] }
            throw CampusError.decoding(reason: "无法识别作业列表，请稍后重试")
        }
        let pattern = #"(\d+)\s*(天|小时|分钟)"#
        var result = [Homework]()
        var seen = Set<String>()
        for item in items {
            guard let box = try item.select("div[role=option]").first(),
                  let title = try box.select("p").first()?.text(), !title.isEmpty else { continue }
            let spans = try box.select("span").array().map { try $0.text() }.filter { !$0.isEmpty }
            let course = spans.first { $0.hasPrefix("《") && $0.hasSuffix("》") } ?? ""
            let raw = spans.first { $0.contains("剩余") && !($0.components(separatedBy: "剩余").last ?? "").captures(pattern).isEmpty }
                ?? spans.first { $0.contains("剩余") || !$0.captures(pattern).isEmpty } ?? ""
            let status = try box.select("span.status").first()?.text() ?? spans.first { $0 != course && $0 != raw } ?? ""
            guard !status.isEmpty else { continue }
            let gray = try item.select(".spanImg img").attr("src").contains("task-work-gray.png")
            let state: Submission = ["已截止","已过期"].contains(status) ? .closed :
                status != "未提交" ? .done : gray ? .closed : .pending
            var units = Set<String>()
            var minutes = 0
            for match in (raw.components(separatedBy: "剩余").last ?? raw).captures(pattern) where units.insert(match[2]).inserted {
                minutes += min(Int(match[1]) ?? 0, 5_256_001) * (match[2] == "天" ? 1440 : match[2] == "小时" ? 60 : 1)
            }
            let due = (1...5_256_000).contains(minutes) ? now.addingTimeInterval(Double(minutes * 60)) : nil
            let data = try item.attr("data")
            let url = taskURL(data)
            let id = CampusClock.id(url?.absoluteString ?? data.or("\(course)|\(title)"))
            if seen.insert(id).inserted {
                result.append(Homework(id: id, course: course, title: title, state: state, due: due, raw: raw, url: url))
            }
        }
        guard !result.isEmpty else { throw CampusError.decoding(reason: "作业数据不完整") }
        return result
    }
}

nonisolated extension ServiceClient {
    func homework() async throws -> [Homework] {
        try await read {
            let page = try await request(URL(string: Homework.base + "stu-work")!, hosts: ["mooc1-api.chaoxing.com"], timeout: 7)
            return try Homework.parse(page.text(), now: Date())
        }
    }
}
