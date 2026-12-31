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
    @Published private(set) var retry = 0
    private var mobileReady: Bool { transcript == nil && repository.cached(selected) != nil }
    var showProgress: Bool { busy && !(retry > 0 && (mobileReady || transcript != nil)) }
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
    func retryDesktop(_ client: ServiceClient) async {
        guard retry > 0 else { return }
        do {
            let attempt = DesktopRetry(failures: retry - 1, mobileReady: mobileReady)
            try await Task.sleep(for: .milliseconds(attempt.delayMillis))
            while busy || monitor?.currentPath.status != .satisfied { try await Task.sleep(for: .seconds(1)) }
            try Task.checkCancellation()
            guard retry > 0 else { return }
            await load(client, exam: false, force: true, automatic: attempt)
        } catch {}
    }
    private let repository = ScoreRepository()

    func load(_ client: ServiceClient, exam: Bool, force: Bool = false, term: String? = nil,
              automatic: DesktopRetry? = nil) async {
        guard !busy, !Task.isCancelled else { return }
        if force && !exam && automatic == nil { retry = 0 }
        if let term {
            selected = term
            grades = repository.cached(term) ?? []
            error = nil
            if repository.cached(term) != nil { return }
        } else if !force, error == nil, let stamp = exam ? lastExam : lastDesktop,
                  (0..<600).contains(Date().timeIntervalSince(stamp)) { return }
        busy = true
        var nextRetry: Int?
        defer {
            busy = false
            // 等移动端查询结束再启动定时任务，避免修改 SwiftUI 的任务标识取消进行中的回退。
            if let nextRetry, !Task.isCancelled { retry = nextRetry }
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
                    let result = try await repository.desktop(client, quick: automatic?.quick == true)
                    try Task.checkCancellation()
                    apply(result)
                } catch {
                    try Task.checkCancellation()
                    nextRetry = retry + 1
                    if let cause = error as? CampusError {
                        switch cause {
                        case .loginProblem, .unsupportedAuthentication:
                            nextRetry = 0
                            throw cause
                        case .serviceHTTP(let status) where (400...499).contains(status) && status != 408:
                            nextRetry = 0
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
                case .sessionExpired, .loginProblem, .unsupportedAuthentication: nextRetry = 0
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
        retry = 0
    }
}
