import Combine
import Foundation

/// The application-wide dependency graph. Feature modules receive this object
/// through SwiftUI's environment instead of constructing networking or storage
/// services in views.
@MainActor
final class HUNAUEnvironment: ObservableObject {
    enum LaunchState: Equatable {
        case loading
        case signedOut
        case signedIn
        case failed
    }

    @Published private(set) var launchState: LaunchState = .loading
    @Published private(set) var session: CampusSession?
    @Published var presentedError: HUNAUAppError?

    let study = StudyCenter()
    let sessionCoordinator: CampusSessionCoordinator
    let localStore: CampusLocalStoreProtocol
    let transport: CampusHTTPTransport

    private var hasRestoredSession = false
    private var restoration: Task<Void, Never>?

    init(
        sessionCoordinator: CampusSessionCoordinator = CampusSessionCoordinator(),
        localStore: CampusLocalStoreProtocol = UserDefaultsCampusLocalStore(),
        transport: CampusHTTPTransport = URLSessionCampusTransport()
    ) {
        self.sessionCoordinator = sessionCoordinator
        self.localStore = localStore
        self.transport = transport
    }

    /// Restores the Keychain session once per app lifetime. A missing session
    /// is a normal signed-out state and does not produce an error alert.
    func restoreSession() async {
        if let restoration {
            await restoration.value
            return
        }
        guard !hasRestoredSession else { return }
        hasRestoredSession = true
        launchState = .loading

        let task = Task { await performRestore() }
        restoration = task
        await task.value
        restoration = nil
    }

    private func performRestore() async {
        do {
            session = try await sessionCoordinator.restore()
            study.activate(session.map { services($0) }, store: localStore)
            launchState = session == nil ? .signedOut : .signedIn
            if let session {
                Task { await Task.yield(); await probe(session) }
            }
        } catch {
            session = nil
            launchState = .failed
            present(error)
        }
    }

    private func probe(_ restored: CampusSession) async {
        let coordinator = sessionCoordinator
        let version = await restored.generation
        let loader = CampusPageLoader(session: restored, transport: transport, cachePolicy: .reloadIgnoringLocalCacheData) {
            guard await coordinator.current === restored else { throw CampusError.sessionExpired }
            if await restored.generation == version { try await coordinator.reauthenticate() }
        }
        let service = "https://\(CampusEndpoint.portalHost)/login"
        guard let url = URL(string: "https://\(CampusEndpoint.ssoHost)/cas/login?service=\(service.queryValue)") else { return }
        do { _ = try await loader.page(start: url) }
        catch let error as CampusError {
            guard session === restored else { return }
            switch error {
            case .sessionExpired, .loginProblem, .unsupportedAuthentication: present(error)
            default: break // 网络暂不可用时保留会话及缓存。
            }
        } catch {}
    }

    func retryRestoreSession() async {
        hasRestoredSession = false
        await restoreSession()
    }

    func bind(session: CampusSession?, password: String? = nil) async {
        do {
            try await sessionCoordinator.bind(session, password: password)
            self.session = session
            study.activate(self.session.map { services($0) }, store: localStore)
            launchState = session == nil ? .signedOut : .signedIn
            presentedError = nil
        } catch {
            present(error)
        }
    }

    func signOut() async {
        await bind(session: nil)
    }

    func signIn(account: String, password: String) async {
        do {
            let session = try await sessionCoordinator.login(account: account, password: password)
            self.session = session
            study.activate(self.session.map { services($0) }, store: localStore)
            launchState = .signedIn
            presentedError = nil
        } catch {
            present(error)
        }
    }

    func makePageLoader(for session: CampusSession) -> CampusPageLoader {
        CampusPageLoader(session: session, transport: transport) { [sessionCoordinator] in
            try await sessionCoordinator.reauthenticate()
        }
    }

    func present(_ error: Error) {
        presentedError = HUNAUAppError(error)
    }

    func dismissError() {
        presentedError = nil
    }
}

struct HUNAUAppError: Identifiable, Equatable {
    let id = UUID()
    let message: String

    init(_ error: Error) {
        if let localized = error as? LocalizedError, let description = localized.errorDescription {
            message = description
        } else {
            message = error.localizedDescription
        }
    }

    init(message: String) {
        self.message = message
    }
}
