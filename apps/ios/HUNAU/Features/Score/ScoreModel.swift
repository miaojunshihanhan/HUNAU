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
    @Published var retry = 0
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
            try await Task.sleep(for: .seconds(1 << min(5, max(0, retry - 1))))
            while busy || monitor?.currentPath.status != .satisfied { try await Task.sleep(for: .seconds(1)) }
            try Task.checkCancellation()
            await load(client, exam: false, force: true)
        } catch {}
    }
    private let repository = ScoreRepository()

    func load(_ client: ServiceClient, exam: Bool, force: Bool = false, term: String? = nil) async {
        guard !busy else { return }
        if let term {
            selected = term
            grades = repository.cached(term) ?? []
            error = nil
            if repository.cached(term) != nil { return }
        } else if !force, error == nil, let stamp = exam ? lastExam : lastDesktop,
                  (0..<600).contains(Date().timeIntervalSince(stamp)) { return }
        busy = true
        defer { busy = false }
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
                    if let cause = error as? CampusError {
                        switch cause {
                        case .loginProblem, .unsupportedAuthentication, .serviceHTTP(status: 403):
                            retry = 0
                            throw cause
                        default: break
                        }
                    }
                    retry += 1
                    guard let choices = try await repository.fallback(client, hasDesktop: transcript != nil, hasRows: !grades.isEmpty) else { return }
                    try Task.checkCancellation()
                    terms = choices
                    if !terms.contains(where: { $0.id == selected }) {
                        selected = terms.first(where: \.current)?.id ?? terms.first?.id ?? ""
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
                case .sessionExpired, .loginProblem, .unsupportedAuthentication: retry = 0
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
