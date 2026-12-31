import SwiftUI
import Combine
import Network

@MainActor final class ScoreModel: ObservableObject {
    @Published var terms = [Semester]()
    @Published var selected = ""
    @Published var grades = [Grade]()
    @Published var exams = [LevelExam]()
    @Published var transcript: Transcript?
    @Published var lastDesktop: Date?
    @Published var lastExam: Date?
    @Published var busy = false
    @Published var error: String?
    @Published private(set) var waiting = false
    private var mobileReady: Bool { transcript == nil && repository.cached(selected) != nil }
    var showProgress: Bool { busy && !(waiting && (mobileReady || transcript != nil)) }
    private var monitor: NWPathMonitor?
    func watch(_ active: Bool) {
        monitor?.cancel()
        monitor = nil
        if active {
            let path = NWPathMonitor()
            path.start(queue: DispatchQueue(label: "score.reachability"))
            monitor = path
        }
    }
    var online: Bool { monitor?.currentPath.status == .satisfied }

    func retryDesktop(_ client: ServiceClient, connected: () -> Bool) async {
        // 保持一个可取消的任务，每轮结束后再等一秒，沿用手动刷新的授权逻辑。
        while waiting && !Task.isCancelled {
            do { try await Task.sleep(for: .seconds(1)) } catch { return }
            guard waiting, !Task.isCancelled else { return }
            if !busy && connected() {
                await load(client, exam: false, force: true, automatic: true)
            }
        }
    }

    private let repository = ScoreRepository()

    func load(_ client: ServiceClient, exam: Bool, force: Bool = false, term: String? = nil,
              automatic: Bool = false) async {
        guard !busy, !Task.isCancelled else { return }
        if force && !exam && !automatic { waiting = false }
        if let term {
            selected = term
            grades = repository.cached(term) ?? []
            error = nil
            if repository.cached(term) != nil { return }
        } else if !force, error == nil, let stamp = exam ? lastExam : lastDesktop,
                  (0..<600).contains(Date().timeIntervalSince(stamp)) { return }
        busy = true
        var nextRetry: Bool?
        defer {
            busy = false
            // 等移动端查询结束再启动定时任务，避免修改 SwiftUI 的任务标识取消进行中的回退。
            if let nextRetry, !Task.isCancelled { waiting = nextRetry }
        }
        error = nil
        let desktop = DesktopScores(client: client)
        let mobile = AcademicGateway(client: client)
        do {
            if exam {
                let rows = try await desktop.exams()
                try Task.checkCancellation()
                exams = rows
                lastExam = Date()
            } else if term == nil {
                do {
                    let result = try await repository.desktop(client)
                    try Task.checkCancellation()
                    apply(result)
                } catch {
                    try Task.checkCancellation()
                    nextRetry = true
                    if let cause = error as? CampusError {
                        switch cause {
                        case .loginProblem, .unsupportedAuthentication:
                            nextRetry = false
                            throw cause
                        case .serviceHTTP(let status) where (400...499).contains(status) && status != 408:
                            nextRetry = false
                        default: break
                        }
                    }
                    guard let choices = try await repository.fallback(client, hasDesktop: transcript != nil, hasRows: mobileReady) else { return }
                    try Task.checkCancellation()
                    terms = choices
                    if !terms.contains(where: { $0.id == selected }) {
                        selected = latestTerm
                    }
                    grades = repository.cached(selected) ?? []
                }
            }
            if !exam && transcript == nil && !selected.isEmpty {
                let rows = try await mobile.grades(selected)
                try Task.checkCancellation()
                repository.save(rows, term: selected)
                grades = rows
            }
            try? await client.coordinator.saveSession()
        } catch {
            guard !Task.isCancelled else { return }
            if !exam, let cause = error as? CampusError {
                switch cause {
                case .sessionExpired, .loginProblem, .unsupportedAuthentication: nextRetry = false
                default: break
                }
            }
            self.error = error.localizedDescription
        }
    }

    var latestTerm: String { terms.first { !$0.id.isEmpty && $0.id != "学期未知" }?.id ?? "" }

    func apply(_ result: Transcript) {
        terms = repository.accept(result)
        if (transcript == nil && selected.isEmpty) || !terms.contains(where: { $0.id == selected }) {
            selected = latestTerm
        }
        grades = repository.cached(selected) ?? []
        transcript = result
        lastDesktop = Date()
        waiting = false
    }
}
