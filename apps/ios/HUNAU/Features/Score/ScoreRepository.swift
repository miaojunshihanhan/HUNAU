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

    func desktop(_ client: ServiceClient, quick: Bool) async throws -> Transcript {
        try await DesktopScores(client: client).courses(quick: quick)
    }

    // 电脑端不可用时，已有成绩保留在原来源，避免静默覆盖。
    func fallback(_ client: ServiceClient, hasDesktop: Bool, hasRows: Bool) async throws -> [Semester]? {
        guard !hasDesktop && !hasRows else { return nil }
        return try await AcademicGateway(client: client).semesters()
    }
}

struct DesktopRetry {
    let delayMillis: Int
    let quick: Bool

    // 仅在已有移动端结果时快速补查，连续三次未恢复后放慢请求。
    init(failures: Int, mobileReady: Bool) {
        let delays = [300, 500, 800]
        if mobileReady && delays.indices.contains(failures) {
            delayMillis = delays[failures]
            quick = true
        } else {
            let exponent = mobileReady ? failures - delays.count + 1 : failures
            delayMillis = 1000 << min(5, max(0, exponent))
            quick = false
        }
    }
}
