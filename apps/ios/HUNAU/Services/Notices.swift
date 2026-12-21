import Foundation
import SwiftSoup

nonisolated struct Notice: Identifiable, Sendable {
    struct Resource: Identifiable, Sendable {
        let id: URL
        let name: String
        let image: Bool
    }
    let id: String
    let code: String
    let title: String
    let body: String
    let sender: String
    let time: String
    var read: Bool
    let resources: [Resource]

    static let base = "https://notice.chaoxing.com"
    static let invalid = CampusError.decoding(reason: "通知数据格式异常，请稍后重试")

    static func parse(_ json: CampusJSON, fallback: Notice? = nil) throws -> Notice {
        var resources = [Resource]()
        var seen = Set<URL>()
        func link(_ name: String, _ raw: String, image: Bool = false) {
            guard !raw.isEmpty, let url = URL(string: raw), url.host != nil, url.user == nil, url.password == nil,
                  ["https","http"].contains(url.scheme?.lowercased() ?? ""), seen.insert(url).inserted else { return }
            let photo = image || ["jpg","jpeg","png","webp","gif"].contains(url.pathExtension.lowercased())
            resources.append(Resource(id: url, name: name.or(url.lastPathComponent.or(url.host ?? "链接")), image: photo))
        }
        var title = ""
        func attachments(_ raw: Any?, depth: Int = 0) {
            guard depth <= 8 else { return }
            if let value = raw as? String, let first = value.first(where: { !$0.isWhitespace }), first == "[" || first == "{" {
                attachments(try? JSONSerialization.jsonObject(with: Data(value.utf8)), depth: depth + 1)
            } else if let values = raw as? [Any] {
                for item in values { attachments(item, depth: depth + 1) }
            } else if let object = raw as? CampusJSON {
                title = title.or(object.field("title"))
                link(object.field("fileName","name","title"), object.field("downloadUrl","fileUrl","url","src"))
                link("图片", object.field("imageUrl","imgUrl","originalUrl"), image: true)
                for value in object.values { attachments(value, depth: depth + 1) }
            }
        }
        attachments(json["attachment"])
        let heading = title.or(json.field("title"))
        for key in ["attachments","files","images"] { attachments(json[key]) }
        let raw = json.field("content","noticeContent")
        let doc = try SwiftSoup.parseBodyFragment(raw, base)
        try doc.select("script,style").remove()
        for img in try doc.select("img[src]") {
            try link(img.attr("alt").or("图片"), img.absUrl("src"), image: true)
        }
        for anchor in try doc.select("a[href]") { try link(anchor.text(), anchor.absUrl("href")) }
        for list in try doc.select("ol") {
            var number = Int(try list.attr("start")) ?? 1
            for item in list.children() where item.tagName() == "li" {
                try item.prependText("\(number). ")
                if number < Int.max { number += 1 }
            }
        }
        var content = ""
        func append(_ node: Node) {
            if let text = node as? TextNode { content += text.getWholeText(); return }
            let tag = (node as? Element)?.tagName() ?? ""
            let block = ["p","div","li","tr","h1","h2","h3","h4","blockquote"].contains(tag)
            if block || tag == "br" { content += "\n" }
            for child in node.getChildNodes() { append(child) }
            if block { content += "\n" }
        }
        if let root = doc.body() { append(root) }
        let body = content.replacingOccurrences(of: "\u{a0}", with: " ")
            .replacingOccurrences(of: #"\n\s*\n"#, with: "\n\n", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines).or(fallback?.body ?? "")
        for match in body.captures(#"https?://[^\s<>"，。；、）]+"#) { link("", match[0]) }
        for resource in fallback?.resources ?? [] where seen.insert(resource.id).inserted { resources.append(resource) }
        let timestamp = json.integer("insertTime")
        let time = timestamp > 0 ? CampusClock.format(Date(timeIntervalSince1970: Double(timestamp) / 1000)) : fallback?.time ?? ""
        let uuid = fallback?.id ?? json.field("uuid")
        guard !uuid.isEmpty else { throw invalid }
        let preview = String(body.prefix { !$0.isNewline }.prefix(100))
        return Notice(id: uuid, code: json.field("idCode").or(fallback?.code ?? ""),
                      title: heading.or(fallback?.title ?? preview.or("学习通知")), body: body,
                      sender: json.field("createrName","sender").or(fallback?.sender ?? ""), time: time,
                      read: fallback?.read ?? (json.field("isread") == "1"), resources: resources)
    }
}

nonisolated struct NoticePage: Sendable {
    let rows: [Notice]
    let next: String
}

nonisolated struct NoticeFeed {
    private(set) var rows = [Notice]()
    private(set) var cursor = ""
    private var seen = Set<String>()

    mutating func apply(_ page: NoticePage, more: Bool) {
        if !more { self = NoticeFeed() }
        seen.insert(cursor)
        cursor = page.rows.isEmpty || seen.contains(page.next) ? "" : page.next
        var ids = Set(rows.map(\.id))
        rows += page.rows.filter { ids.insert($0.id).inserted }
    }

    mutating func mark(_ id: String) {
        if let i = rows.firstIndex(where: { $0.id == id }) { rows[i].read = true }
    }
}

nonisolated extension ServiceClient {
    private func noticeRequest(_ path: String, form: String? = nil) async throws -> String {
        guard let url = URL(string: Notice.base + path) else { throw CampusError.invalidURL }
        let headers = form == nil ? [:] : ["Referer": Notice.base + "/pc/notice/myNotice", "X-Requested-With": "XMLHttpRequest"]
        let page = try await request(url, hosts: ["notice.chaoxing.com"], headers: headers, form: form)
        let text = page.text().trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("<") {
            if ["passport2.chaoxing.com", "/login", "登录"].contains(where: { text.contains($0) }) { throw CampusError.sessionExpired }
            throw Notice.invalid
        }
        return text
    }

    func notices(year: Int, cursor: String) async throws -> NoticePage {
        let keys = ["notice_type","sort","folderUUID","kw","startTime","endTime","gKw","gName","tag","fidsCode","filterSenderPuids","filterTags"]
        let form = "type=2&year=\(year)&lastValue=\(cursor.queryValue)&queryFolderNoticePrevYear=0" + keys.map { "&\($0)=" }.joined()
        return try await read {
            let json = try await noticeRequest("/pc/notice/getNoticeList", form: form).object()
            guard json.field("errorMsg").isEmpty else { throw CampusError.decoding(reason: "通知列表加载失败") }
            guard let notices = json["notices"] as? CampusJSON else { throw Notice.invalid }
            guard let list = notices["list"], !(list is NSNull) else { return NoticePage(rows: [], next: "") }
            guard let items = list as? [CampusJSON] else { throw Notice.invalid }
            return NoticePage(rows: try items.map { try Notice.parse($0) }, next: notices.field("lastGetId"))
        }
    }

    func detail(_ row: Notice) async throws -> Notice {
        try await read {
            guard row.id != ".", row.id != ".." else { throw Notice.invalid }
            let json = try await noticeRequest("/pc/notice/\(row.id.queryValue)/getNoticeDetail?sendTag=0").object()
            guard json["status"] as? Bool == true || json.field("status") == "true",
                  let data = json["msg"] as? CampusJSON else { throw Notice.invalid }
            return try Notice.parse(data, fallback: row)
        }
    }

    // This GET changes server state. Never pass it through read() or campusRead().
    func markRead(_ code: String) async throws {
        guard !code.isEmpty else { throw Notice.invalid }
        let result = try await noticeRequest("/mobile/notice/setNoticeRead?noticeId=\(code.queryValue)")
        if ["false","0"].contains(result.lowercased()) { throw Notice.invalid }
        if result.hasPrefix("{") {
            let json = try result.object()
            if ["false","0"].contains(json.field("status","success","result").lowercased()) ||
                !json.field("errorMsg").isEmpty { throw Notice.invalid }
        }
    }
}
