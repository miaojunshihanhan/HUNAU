import Foundation
import Combine
import BackgroundTasks
import UserNotifications

struct StudyPreferences: Codable, Equatable {
    var courses = false
    var lead = 20
    var homework = true
    var hours48 = true
    var hours24 = true
    var live = true
}

struct HomeworkCache: Codable {
    var rows = [Homework]()
    var lastSync: Date?
}

@MainActor final class StudyCenter: NSObject, ObservableObject, UNUserNotificationCenterDelegate {
    static let refreshID = "com.campusbox.HUNAU.study"
    @Published var link: URL?
    var original: CoursePlan?
    @Published var changes = [CourseChange]()
    @Published var plan: CoursePlan?
    @Published var imported = ""
    @Published private(set) var preferences = StudyPreferences()
    @Published var homework = [Homework]()
    @Published var busy = false
    @Published var error: String?
    @Published private(set) var allowed = false
    @Published var alertError: String?

    let center = UNUserNotificationCenter.current()
    private(set) var client: ServiceClient?
    private(set) var store: CampusLocalStoreProtocol?
    private(set) var owner = ""
    private var pendingOwner: String?
    var lastSync: Date?
    var refreshTask: Task<Void, Never>?
    private var deliveryTask: Task<Void, Never>?
    @Published private var readIDs = Set<String>()
    var incoming = [Homework]()

    override init() {
        super.init()
        center.delegate = self
    }

    func activate(_ next: ServiceClient?, store: CampusLocalStoreProtocol) {
        if client != nil && client?.session !== next?.session { link = nil }
        let newOwner = next.map { CampusClock.id($0.session.account) } ?? ""
        if let pendingOwner, pendingOwner != newOwner { link = nil }
        pendingOwner = nil
        refreshTask?.cancel()
        refreshTask = nil
        deliveryTask?.cancel()
        incoming = []
        alertError = nil
        error = nil
        busy = false
        owner = newOwner
        client = next
        self.store = store
        let saved = next.flatMap { store.schedule(account: $0.session.account) }
        restorePlan(CoursePlan.cached(saved))
        imported = saved?.importedAt ?? ""
        preferences = value("preferences") ?? StudyPreferences()
        let cache: HomeworkCache = value("homework") ?? HomeworkCache()
        readIDs = value("readIDs") ?? []
        homework = cache.rows
        lastSync = cache.lastSync
        publishWidget()
        if next == nil {
            link = nil
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.refreshID)
        }
        Task { await refresh(force: false) }
    }

    func value<T: Decodable>(_ key: String) -> T? {
        guard !owner.isEmpty, let raw = store?.setting("study.\(owner).\(key)") else { return nil }
        return try? JSONDecoder().decode(T.self, from: Data(raw.utf8))
    }
    func save<T: Encodable>(_ key: String, _ value: T) {
        guard !owner.isEmpty, let data = try? JSONEncoder().encode(value) else { return }
        store?.setSetting("study.\(owner).\(key)", value: String(decoding: data, as: UTF8.self))
    }

    func hasRead(_ row: Homework) -> Bool { readIDs.contains(row.id) }

    func markSeen(_ row: Homework) {
        readIDs.insert(row.id)
        readIDs.formIntersection(homework.map(\.id))
        save("readIDs", readIDs)
    }

    func permission(request: Bool) async {
        if request {
            let status = await CampusSystemPermissions.shared.request(.notifications)
            allowed = status == .authorized
        } else {
            allowed = await CampusSystemPermissions.shared.status(for: .notifications) == .authorized
        }
    }

    func update(_ draft: StudyPreferences, request: Bool) async {
        let active = client?.session
        preferences = draft
        save("preferences", draft)
        if request { await permission(request: true) }
        guard active === client?.session else { return }
        await refresh(force: false)
    }

    func preview() async {
        await permission(request: true)
        guard allowed else { return }
        let content = UNMutableNotificationContent()
        content.title = "课程提醒测试"
        content.body = "\(preferences.lead) 分钟后上课"
        content.sound = .default
        do { try await center.add(UNNotificationRequest(identifier: "study.preview", content: content, trigger: nil)) }
        catch { alertError = error.localizedDescription }
    }

    func background() async {
        scheduleBackground()
        await withTaskCancellationHandler {
            await refresh(force: false)
        } onCancel: {
            Task { @MainActor in
                self.refreshTask?.cancel()
                self.refreshTask = nil
                self.busy = false
            }
        }
    }

    func scheduleBackground() {
        let scheduler = BGTaskScheduler.shared
        scheduler.cancel(taskRequestWithIdentifier: Self.refreshID)
        guard client != nil, preferences.homework || preferences.courses else { return }
        let request = BGAppRefreshTaskRequest(identifier: Self.refreshID)
        let now = Date()
        let next = lastSync?.addingTimeInterval(3600) ?? now.addingTimeInterval(3600)
        request.earliestBeginDate = next > now && next <= now.addingTimeInterval(3600) ? next : now.addingTimeInterval(3600)
        do { try scheduler.submit(request) }
        catch { alertError = "系统未启用后台刷新，打开应用时将重新同步。" }
    }

    func reconcile() async {
        let previous = deliveryTask
        let task = Task {
            await previous?.value
            guard !Task.isCancelled else { return }
            scheduleBackground()
            await permission(request: false)
            await deliver()
        }
        deliveryTask = task
        await task.value
    }

    func open(_ url: URL) {
        guard url.scheme == "hunau", ["course","homework"].contains(url.host ?? "") else { return }
        link = url
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                             willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .sound]
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        guard let text = info["url"] as? String, let url = URL(string: text), let target = info["owner"] as? String else { return }
        await MainActor.run {
            if self.owner.isEmpty { self.pendingOwner = target }
            if self.owner.isEmpty || self.owner == target { self.open(url) }
        }
    }
}
