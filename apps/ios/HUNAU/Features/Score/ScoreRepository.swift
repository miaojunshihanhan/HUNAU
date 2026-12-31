import Foundation

@MainActor final class ScoreRepository {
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
