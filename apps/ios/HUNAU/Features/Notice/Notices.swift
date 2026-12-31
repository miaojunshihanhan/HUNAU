import Foundation
import SwiftUI
import SwiftSoup

nonisolated struct Notice: Identifiable, Sendable {
    struct Resource: Identifiable, Sendable {
        let id: URL
        let name: String
        let image: Bool
        let homework: Bool
        let file: Bool
        let suffix: String
    }
    let id: String
    let code: String
    let title: String
    let body: String
    let sender: String
    let time: String
    var read: Bool
    let resources: [Resource]
    let formatted: AttributedString
    var survey: Bool { sender.serviceTrim == "学工系统" && title.contains("问卷") }

    func opensSurvey(_ resource: Resource) -> Bool {
        guard survey, !resource.file, !resource.image, !resource.homework else { return false }
        return resource.name.contains("问卷") || resource.id.path.lowercased().contains("/wjdc/") ||
            (resource.id.host == "xgxt.hunau.edu.cn" && resources.filter { !$0.file && !$0.image && !$0.homework }.count == 1)
    }

    var studyLink: URL? {
        code.isEmpty ? nil : URL(string: Self.base + "/mobile/notice/detail?noticeId=" + code.queryValue)
    }

    static let base = "https://notice.chaoxing.com"
    static let invalid = CampusError.decoding(reason: "通知数据格式异常，请稍后重试")

    static func parse(_ json: CampusJSON, fallback: Notice? = nil) throws -> Notice {
        var resources = [Resource]()
        var seen = Set<URL>()
        func link(_ name: String, _ raw: String, image: Bool = false, work: Bool = false, file: Bool = false, objectID: String = "") {
            var address = work && raw.isEmpty ? base + "/homework" : raw
            if address.hasPrefix("http://"), URL(string:address)?.host?.hasSuffix(".chaoxing.com") == true {
                address = "https://" + address.dropFirst(7)
            }
            // 无 URL 的云盘条目只用对象 ID 去重，不生成下载链接。
            if address.isEmpty && file && !objectID.isEmpty {
                address = "notice-file://object/" + objectID.queryValue
            }
            guard !address.isEmpty, let url = URL(string: address, relativeTo: address.hasPrefix("/") ? URL(string: base) : nil)?.absoluteURL,
                  url.host != nil, url.user == nil, url.password == nil,
                  (["https","http"].contains(url.scheme?.lowercased() ?? "") || (file && url.scheme == "notice-file")), seen.insert(url).inserted else { return }
            let photos = ["jpg","jpeg","png","webp","gif"]
            let types = ["pdf","doc","docx","xls","xlsx","ppt","pptx","txt","csv","rtf","zip","wps","et"]
            let ext = [(name as NSString).pathExtension.lowercased(), url.pathExtension.lowercased()]
                .first { photos.contains($0) || types.contains($0) } ?? ""
            let photo = image || photos.contains(ext)
            let document = !photo && (file || types.contains(ext))
            let matches = !address.captures(#"(?i)(?:/|[?&=])(?:work|homework|assignment)(?:id|detail|list|url|/|[?&=.]|$)"#).isEmpty
            let homework = !photo && !types.contains(ext) && (work || (!document && (name.contains("作业") || matches)))
            if homework && resources.contains(where: { $0.homework }) { return }
            resources.append(Resource(id: url, name: name.or(url.lastPathComponent.or(url.host ?? "链接")),
                                      image: photo, homework: homework, file: document, suffix: ext))
        }
        var title = ""
        // 服务端可能将带样式的正文放在独立字段或字符串化的附件内。
        var rich = ""
        func collectBody(_ source: CampusJSON) {
            if rich.contains("style") { return }
            for key in ["rtf_content","rtfContent","htmlContent","contentHtml","richContent","richText","html","content","noticeContent"] {
                guard var value = source[key] as? String else { continue }
                if value.contains("&lt;"), let decoded = try? Entities.unescape(Array(value.utf8)) {
                    value = String(decoding:decoded, as:UTF8.self)
                }
                if !value.captures(#"(?i)<(?:p|br|strong|b|u|font|span|mark|div|h[1-6]|li|a|img)\b"#).isEmpty,
                   rich.isEmpty || value.contains("style") { rich = value }
                if rich.contains("style") { return }
            }
        }
        collectBody(json)
        func attachments(_ raw: Any?, depth: Int = 0) {
            guard depth <= 8 else { return }
            if let value = raw as? String, let first = value.first(where: { !$0.isWhitespace }), first == "[" || first == "{" {
                attachments(try? JSONSerialization.jsonObject(with: Data(value.utf8)), depth: depth + 1)
            } else if let values = raw as? [Any] {
                for item in values { attachments(item, depth: depth + 1) }
            } else if let object = raw as? CampusJSON {
                collectBody(object)
                title = title.or(object.field("title"))
                let name = object.field("fileName","filename","name","title","workName")
                let direct = object.field("downloadUrl","downloadURL","downloadurl","download_url","fileUrl","fileurl")
                let objectID = object.field("objectId","objectid","objectID")
                let work = !object.field("workId","workid","homeworkId","workUrl").isEmpty
                // 部分云盘文件只返回对象 ID 和文件名。
                let cloud = !objectID.captures("^[A-Za-z0-9_-]+$").isEmpty && name.contains(".")
                let address = object.field("url","src","workUrl","link","href").or(direct)
                link(name, address, work: work, file: !direct.isEmpty || cloud, objectID: cloud ? objectID : "")
                link("图片", object.field("imageUrl","imgUrl","originalUrl"), image: true)
                for (key, value) in object {
                    if ["attwork","atthomework","attcoursework"].contains(key.lowercased()), !(value is NSNull) {
                        link("课程作业", "", work: true)
                    }
                    attachments(value, depth: depth + 1)
                }
            }
        }
        attachments(json["attachment"])
        let heading = json.field("title").or(title)
        for key in ["attachments","files","images","attachmentList","attachList"] { attachments(json[key]) }
        let raw = rich.or(json.field("htmlContent","content","noticeContent","rtf_content","rtfContent"))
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
        for item in try doc.select("ul > li") { try item.prependText("• ") }
        var formatted = AttributedString()
        var content = ""
        func append(_ node: Node) {
            if let text = node as? TextNode {
                let value = text.getWholeText()
                content += value
                formatted += Self.markdown(value)
                return
            }
            let tag = (node as? Element)?.tagName() ?? ""
            let block = ["p","div","li","tr","h1","h2","h3","h4","blockquote"].contains(tag)
            if block || tag == "br" { content += "\n" }
            if tag == "br" || (block && !formatted.characters.isEmpty && formatted.characters.last != "\n") {
                formatted += AttributedString("\n")
            }
            let start = formatted.endIndex
            for child in node.getChildNodes() { append(child) }
            if let element = node as? Element, formatted.endIndex > start {
                let range = start..<formatted.endIndex
                let css = ((try? element.attr("style")) ?? "").lowercased().replacingOccurrences(of: " ", with: "")
                if ["b","strong","h1","h2","h3","h4"].contains(tag) || !css.captures("font-weight:(bold|[6-9]00)").isEmpty {
                    formatted[range].inlinePresentationIntent = .stronglyEmphasized
                }
                if tag == "i" || tag == "em" || css.contains("font-style:italic") { formatted[range].inlinePresentationIntent = .emphasized }
                if tag == "u" || tag == "a" || css.contains("underline") { formatted[range].underlineStyle = .single }
                if ["h1","h2","big"].contains(tag) || !css.captures(#"font-size:([2-9]\dpx|1\.[3-9]em)"#).isEmpty {
                    formatted[range].font = Font.title2.bold()
                }
                if let color = Self.color(css, "color", (try? element.attr("color")) ?? "") { formatted[range].foregroundColor = color }
                if let background = Self.color(css.replacingOccurrences(of:"background:",with:"background-color:"), "background-color", tag == "mark" ? "#fff39b" : "") { formatted[range].backgroundColor = background }
            }
            if block {
                content += "\n"
                if formatted.characters.last != "\n" { formatted += AttributedString("\n") }
            }
        }
        if let root = doc.body() { append(root) }
        let body = content.replacingOccurrences(of: "\u{a0}", with: " ")
            .replacingOccurrences(of: #"\n\s*\n"#, with: "\n\n", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines).or(fallback?.body ?? "")
        for match in body.captures(#"(?:\[([^\]]+)]\()?(https?://[^\s<>"，。；、）)]+)"#) { link(match[1],match[2]) }
        for resource in fallback?.resources ?? [] where seen.insert(resource.id).inserted {
            if !resource.homework || !resources.contains(where: { $0.homework }) { resources.append(resource) }
        }
        let timestamp = json.integer("insertTime")
        let time = timestamp > 0 ? CampusClock.format(Date(timeIntervalSince1970: Double(timestamp) / 1000)) : fallback?.time ?? ""
        let uuid = fallback?.id ?? json.field("uuid")
        guard !uuid.isEmpty else { throw invalid }
        let preview = String(body.prefix { !$0.isNewline }.prefix(100))
        return Notice(id: uuid, code: json.field("idCode").or(fallback?.code ?? ""),
                      title: heading.or(fallback?.title ?? preview.or("学习通知")), body: body,
                      sender: json.field("createrName","sender").or(fallback?.sender ?? ""), time: time,
                      read: fallback?.read ?? (json.field("isread") == "1"), resources: resources,
                      formatted: (raw.isEmpty || (rich.isEmpty && fallback?.body == body)) ? fallback?.formatted ?? AttributedString(body) : formatted)
    }
    private static func markdown(_ value: String) -> AttributedString {
        var result = AttributedString()
        for (index, line) in value.components(separatedBy: "\n").enumerated() {
            if index > 0 { result += AttributedString("\n") }
            let heading = !line.captures("^#{1,6} ").isEmpty
            let text = line.replacingOccurrences(of: "^#{1,6} ", with: "", options: .regularExpression)
                .replacingOccurrences(of: "^[-*+] ", with: "• ", options: .regularExpression)
                .replacingOccurrences(of: "^> ", with: "┃ ", options: .regularExpression)
                .replacingOccurrences(of: #"!?\[([^\]]+)]\(https?://[^\s)]+\)"#, with: "$1", options: .regularExpression)
            var part = (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(text)
            // 正文链接由附件区统一分流，避免系统默认打开浏览器。
            part.link = nil
            if heading { part.font = Font.title2.bold() }
            result += part
        }
        return result
    }

    private static func color(_ css: String, _ key: String, _ fallback: String) -> Color? {
        var value = (css.captures("(?:^|;)" + key + ":([^;]+)").first?[1] ?? fallback).replacingOccurrences(of:"!important",with:"")
        if value.count == 4 && value.first == "#" { value = "#" + value.dropFirst().map { String(repeating:String($0),count:2) }.joined() }
        if let named = ["red":Color.red,"blue":.blue,"green":.green,"yellow":.yellow][value] { return named }
        if let rgb = value.captures(#"^rgb\((\d{1,3}),(\d{1,3}),(\d{1,3})\)$"#).first {
            let parts = rgb.dropFirst().map { min(Double($0) ?? 0, 255) / 255 }
            return Color(red: parts[0], green: parts[1], blue: parts[2])
        }
        guard value.count == 7, value.first == "#", let hex = Int(value.dropFirst(), radix: 16) else { return nil }
        return Color(red: Double(hex >> 16) / 255, green: Double((hex >> 8) & 255) / 255, blue: Double(hex & 255) / 255)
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
