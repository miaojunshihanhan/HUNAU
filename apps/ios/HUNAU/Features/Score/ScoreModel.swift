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
    var showProgress: Bool { busy && !(mobileReady || (waiting && transcript != nil)) }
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
    private var previewStarted = false

    func prepare(_ client: ServiceClient) async {
        guard !busy, transcript == nil else { return }
        await repository.prepare(client)
    }

    private func previewIfSlow(_ client: ServiceClient) async throws {
        guard transcript == nil, !mobileReady else { return }
        try await Task.sleep(for: .milliseconds(800))
        try Task.checkCancellation()
        previewStarted = true
        try await loadMobile(client)
    }

    private func loadMobile(_ client: ServiceClient) async throws {
        guard let choices = try await repository.fallback(client, hasDesktop: transcript != nil, hasRows: mobileReady) else { return }
        try Task.checkCancellation()
        guard transcript == nil else { return }
        terms = choices
        if !terms.contains(where: { $0.id == selected }) { selected = latestTerm }
        guard !selected.isEmpty else { return }
        try await loadTerm(client)
    }

    private func loadTerm(_ client: ServiceClient) async throws {
        let term = selected
        let rows = try await AcademicGateway(client: client).grades(term)
        try Task.checkCancellation()
        guard transcript == nil, selected == term else { return }
        repository.save(rows, term: term)
        grades = rows
    }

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
        do {
            if exam {
                let rows = try await repository.exams(client)
                try Task.checkCancellation()
                exams = rows
                lastExam = Date()
            } else if term == nil {
                previewStarted = false
                // 等待预认证也计入 800 毫秒。离开此分支时自动取消尚未结束的移动端任务。
                async let preview: Void = self.previewIfSlow(client)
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
                    if previewStarted {
                        // 已经发起移动端请求时复用其结果，不再请求第二次。
                        try await preview
                    }
                }
            }
            if !exam && transcript == nil {
                if term != nil { try await loadTerm(client) }
                else if !previewStarted { try await loadMobile(client) }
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
