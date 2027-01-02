import Foundation

nonisolated struct SavedScores: Codable {
    let stamp: Date
    let rows: [[String: String]]
    let summary: [String: String]

    var result: Transcript { Transcript(grades: rows.map { Grade(fields: $0) }, summary: summary) }
}

@MainActor final class ScoreRepository {
    private var store: CampusLocalStoreProtocol?
    private var cacheKey: String?

    func bind(_ storage: CampusLocalStoreProtocol, account: String) -> SavedScores? {
        let key = "scores.v1." + account
        store = storage
        cacheKey = key
        guard let raw = storage.setting(key),
              let saved = try? JSONDecoder().decode(SavedScores.self, from: Data(raw.utf8)),
              saved.rows.allSatisfy({ $0["课程名称"] != nil }) else { return nil }
        return saved
    }

    func persist(_ result: Transcript, stamp: Date) {
        let saved = SavedScores(stamp: stamp, rows: result.grades.map(\.fields), summary: result.summary)
        guard let cacheKey, let data = try? JSONEncoder().encode(saved) else { return }
        store?.setSetting(cacheKey, value: String(decoding: data, as: UTF8.self))
    }

    static func mobileTerms(_ choices: [Semester], now: Date = Date()) -> [Semester] {
        // 学期已降序排列，当前学期前的条目尚未开始。
        if let index = choices.firstIndex(where: { $0.current }) { return Array(choices[index...]) }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai")!
        let year = calendar.component(.year, from: now)
        let month = calendar.component(.month, from: now)
        let cutoff = month >= 9 ? year * 10 + 1 : (year - 1) * 10 + (month == 1 ? 1 : 2)
        return choices.filter { term in
            guard let match = term.id.captures(#"^(\d{4})(?:-\d{4})?-?([12])$"#).first,
                  let start = Int(match[1]), let half = Int(match[2]) else { return true }
            return start * 10 + half <= cutoff
        }
    }

    private var cache = [String: [Grade]]()
    func cached(_ term: String) -> [Grade]? { cache[term] }
    func save(_ rows: [Grade], term: String) { cache[term] = rows }

    static func index(_ result: Transcript) -> (terms: [Semester], groups: [String:[Grade]]) {
        var groups = Dictionary(grouping: result.grades, by: { $0.term.isEmpty ? "学期未知" : $0.term })
        let terms = [Semester(id: "", name: "全部学期")] + groups.keys.sorted(by: >).map { Semester(id: $0, name: $0) }
        groups[""] = result.grades
        return (terms, groups)
    }

    func accept(_ result: Transcript) -> [Semester] {
        let index = Self.index(result)
        cache = index.groups
        return index.terms
    }

    static func source(stamp: Date?, mobileAvailable: Bool) -> String? {
        if let stamp { return "电脑端教务 · 更新于 \(CampusClock.format(stamp, "MM-dd HH:mm"))" }
        return mobileAvailable ? "移动端教务" : nil
    }

    private var preparation: Task<Void, Never>?

    func prepare(_ client: ServiceClient) async {
        guard preparation == nil, !Task.isCancelled else { return }
        // 预认证失败不影响登录，正式查询仍会检查票据并按需认证。
        let task = Task<Void, Never> { try? await DesktopScores(client: client).prepare() }
        preparation = task
        defer { preparation = nil }
        await withTaskCancellationHandler {
            await task.value
        } onCancel: { task.cancel() }
    }

    func desktop(_ client: ServiceClient) async throws -> Transcript {
        await preparation?.value
        try Task.checkCancellation()
        return try await DesktopScores(client: client).courses()
    }

    func exams(_ client: ServiceClient) async throws -> [LevelExam] {
        await preparation?.value
        try Task.checkCancellation()
        return try await DesktopScores(client: client).exams()
    }

    // 电脑端不可用时，已有成绩保留在原来源，避免静默覆盖。
    func fallback(_ client: ServiceClient, hasDesktop: Bool, hasRows: Bool) async throws -> [Semester]? {
        guard !hasDesktop && !hasRows else { return nil }
        return try await AcademicGateway(client: client).semesters()
    }
}
