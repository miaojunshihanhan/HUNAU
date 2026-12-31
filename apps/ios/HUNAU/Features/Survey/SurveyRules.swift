import Foundation

nonisolated struct SurveyRow: Sendable {
    let task, title, start, end: String
    var done: Bool
    // 提交状态用于展示，能否重新提交取决于截止时间和服务端权限。
    var status: Int { done ? 2 : (expired ? 3 : 1) }
    var expired: Bool {
        let clock = DateFormatter()
        clock.locale = Locale(identifier: "en_US_POSIX")
        clock.timeZone = TimeZone(identifier: "Asia/Shanghai")
        clock.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return !end.isEmpty && String(end.replacingOccurrences(of: "T", with: " ").prefix(19)) <= clock.string(from: Date())
    }
}

nonisolated struct SurveyField: Identifiable, Sendable {
    let id, title, kind: String
    let required, multi: Bool
    let options: [(String,String)]
    var answers: [String]

    init(_ raw: CampusJSON) throws {
        id = raw.field("dm")
        title = [raw.field("stmc"),raw.field("stsm")].filter { !$0.isEmpty }.joined(separator: "\n")
        let type = raw.field("stType")
        kind = type == "4" ? raw.field("txType") : ""
        required = raw.field("btInd") == "1"
        multi = type == "2"
        let choices = (raw["stxxList"] as? [CampusJSON] ?? []).map { ($0.field("dm"), $0.field("mc","name")) }
        guard !id.isEmpty, !choices.isEmpty || !["1","2"].contains(type) else { throw CampusError.invalidResponse }
        options = choices
        let value = raw.field("jg")
        answers = choices.isEmpty ? [value] : value.components(separatedBy: CharacterSet(charactersIn: ",，、;；"))
            .map { $0.serviceTrim }.filter { !$0.isEmpty }.map { v in choices.first { $0.1 == v }?.0 ?? v }
    }

    var valid: Bool {
        guard let first = answers.first?.serviceTrim, !first.isEmpty else { return !required }
        if !options.isEmpty { return answers.allSatisfy { v in options.contains { $0.0 == v } } }
        if kind == "2" { return first.range(of: "^[+0-9 -]{6,20}$", options: .regularExpression) != nil }
        if ["3","4"].contains(kind) {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyy-MM-dd"
            guard let date = formatter.date(from: first) else { return false }
            return formatter.string(from: date) == first
        }
        return true
    }
}

nonisolated struct SurveyPaper: Sendable {
    let row: SurveyRow
    let key: String
    let allowed: Bool
    var editable: Bool { allowed && !row.expired }
    var fields: [SurveyField]
}
