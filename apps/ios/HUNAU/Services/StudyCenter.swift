import Foundation
import Combine
import WidgetKit
import BackgroundTasks
import UserNotifications
import UIKit

struct StudyPreferences: Codable, Equatable {
    var courses = false
    var lead = 20
    var homework = true
    var hours48 = true
    var hours24 = true
    var live = true
}

private struct HomeworkCache: Codable {
    var rows = [Homework]()
    var lastSync: Date?
}

@MainActor final class StudyCenter: NSObject, ObservableObject, UNUserNotificationCenterDelegate {
    static let refreshID = "com.campusbox.HUNAU.study"
    @Published var link: URL?
    private(set) var original: CoursePlan?
    @Published private(set) var changes = [CourseChange]()
    @Published private(set) var plan: CoursePlan?
    @Published private(set) var imported = ""
    @Published private(set) var preferences = StudyPreferences()
    @Published private(set) var homework = [Homework]()
    @Published private(set) var busy = false
    @Published private(set) var error: String?
    @Published private(set) var allowed = false
    @Published var alertError: String?

    private let center = UNUserNotificationCenter.current()
    private var client: ServiceClient?
    private var store: CampusLocalStoreProtocol?
    private var owner = ""
    private var pendingOwner: String?
    private var lastSync: Date?
    private var refreshTask: Task<Void, Never>?
    private var deliveryTask: Task<Void, Never>?
    @Published private var readIDs = Set<String>()
    private var incoming = [Homework]()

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

    private func value<T: Decodable>(_ key: String) -> T? {
        guard !owner.isEmpty, let raw = store?.setting("study.\(owner).\(key)") else { return nil }
        return try? JSONDecoder().decode(T.self, from: Data(raw.utf8))
    }
    private func save<T: Encodable>(_ key: String, _ value: T) {
        guard !owner.isEmpty, let data = try? JSONEncoder().encode(value) else { return }
        store?.setSetting("study.\(owner).\(key)", value: String(decoding: data, as: UTF8.self))
    }

    func hasRead(_ row: Homework) -> Bool { readIDs.contains(row.id) }

    func markSeen(_ row: Homework) {
        readIDs.insert(row.id)
        readIDs.formIntersection(homework.map(\.id))
        save("readIDs", readIDs)
    }

    func savePlan(_ newPlan: CoursePlan, for session: CampusSession, manual: Bool) throws {
        guard client?.session === session, let store else { throw CampusError.sessionExpired }
        let raw = try JSONEncoder().encode(newPlan)
        if !manual {
            // 导入整表时清空原有调整，手动新增一门课程时保留。
            if let original { save(original.changeKey, [CourseChange]()) }
            save(newPlan.changeKey, [CourseChange]())
            original = nil
            changes = []
            plan = nil
            imported = CampusClock.format(Date())
        }
        store.saveSchedule(account: session.account, value: String(decoding: raw, as: UTF8.self), importedAt: imported)
        restorePlan(newPlan)
        publishWidget()
        Task { await reconcile() }
    }

    private func restorePlan(_ source: CoursePlan?) {
        original = source
        changes = source.flatMap { value($0.changeKey) as [CourseChange]? } ?? []
        plan = source?.adjusted(changes).plan
    }

    func adjust(_ rules: [CourseChange], for session: CampusSession) {
        guard let original, client?.session === session else { return }
        save(original.changeKey, rules)
        changes = rules
        plan = original.adjusted(rules).plan
        publishWidget()
        Task { await reconcile() }
    }

    private func publishWidget() {
        let group = UserDefaults(suiteName: CoursePlan.group)
        group?.set(client != nil, forKey: "signedIn")
        group?.set(plan.flatMap { try? JSONEncoder().encode($0) }, forKey: CoursePlan.widgetKey)
        WidgetCenter.shared.reloadAllTimelines()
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

    func refresh(force: Bool) async {
        if let refreshTask { await refreshTask.value; return }
        if !force {
            await reconcile()
            let elapsed = Date().timeIntervalSince(lastSync ?? .distantPast)
            guard preferences.homework && (elapsed < 0 || elapsed >= 3600) else { return }
            if let refreshTask { await refreshTask.value; return }
        }
        guard let client, !Task.isCancelled else { return }
        busy = true
        error = nil
        let task = Task { [weak self] in
            guard let self else { return }
            do {
                let rows = try await client.homework()
                try Task.checkCancellation()
                guard self.client?.session === client.session else { return }
                let old = Dictionary(self.homework.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
                self.homework = rows.map { $0.stabilize(old[$0.id]) }
                if self.lastSync != nil && self.preferences.homework {
                    self.incoming += self.homework.filter { old[$0.id] == nil }.prefix(5)
                }
                self.lastSync = Date()
                self.save("homework", HomeworkCache(rows: self.homework, lastSync: self.lastSync))
            } catch {
                guard !Task.isCancelled else { return }
                self.error = error.localizedDescription + (self.homework.isEmpty ? "" : "，当前显示缓存")
            }
            await self.reconcile()
            guard !Task.isCancelled else { return }
            self.busy = false
            self.refreshTask = nil
        }
        refreshTask = task
        await task.value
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

    private func scheduleBackground() {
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

    private func reconcile() async {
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

    private struct Alert {
        let id: String
        let date: Date
        let title: String
        let body: String
        let link: URL
    }

    private func alerts(at now: Date) -> [Alert] {
        var result = [Alert]()
        if preferences.courses, let plan {
            let week = max(1, plan.week(now))
            if week <= plan.weeks {
                for number in week...plan.weeks {
                    for row in plan.occurrences(number) {
                        guard let start = row.start, start > now else { continue }
                        let date = start.addingTimeInterval(-Double(preferences.lead * 60))
                        result.append(Alert(id: "study.\(owner).course.\(row.id)", date: date, title: row.lesson.name,
                                            body: row.lesson.room.or("地点待定") + " · " + CampusClock.format(start, "HH:mm"), link: row.url))
                    }
                    if result.count >= 60 { break }
                }
            }
        }
        if preferences.homework {
            for row in homework where row.status(now) == .pending {
                guard let due = row.due else { continue }
                for hours in [48,24] {
                    guard hours == 48 ? preferences.hours48 : preferences.hours24 else { continue }
                    let date = due.addingTimeInterval(-Double(hours * 3600))
                    if date <= now && row.window(now) != hours { continue }
                    let tag = "study.\(owner).hw.\(row.id).\(Int(due.timeIntervalSince1970)).\(hours)"
                    result.append(Alert(id: tag, date: date, title: "作业将在 \(hours) 小时内截止",
                                        body: row.course + " " + row.title, link: URL(string: "hunau://homework?id=\(row.id)")!))
                }
            }
        }
        return result.sorted { $0.date < $1.date }
    }

    private func deliver() async {
        let pending = await center.pendingNotificationRequests()
        let delivered = await center.deliveredNotifications()
        guard !Task.isCancelled else { return }
        let now = Date()
        let active = client != nil && allowed
        let rows = active ? alerts(at: now) : []
        let valid = Set(rows.map(\.id))
        let existing = Set(delivered.map { $0.request.identifier })
        let stale = existing.filter { tag in
            guard tag.hasPrefix("study.") else { return false }
            if active && tag.hasPrefix("study.\(owner).new.") && preferences.homework { return false }
            return !valid.contains(tag)
        }
        center.removeDeliveredNotifications(withIdentifiers: Array(stale))
        var history: [String: Date] = value("alerts") ?? [:]
        let queue = rows.filter { alert in
            if let date = history[alert.id], date <= now || existing.contains(alert.id) { return false }
            return true
        }.prefix(60)
        let desired = Set(queue.map(\.id))
        let obsolete = pending.map(\.identifier).filter { $0.hasPrefix("study.") && !desired.contains($0) }
        center.removePendingNotificationRequests(withIdentifiers: obsolete)
        guard active else {
            incoming = []
            return
        }
        history = history.filter { valid.contains($0.key) && ($0.value <= now || desired.contains($0.key)) }
        var requests = Array(queue)
        if preferences.homework {
            for row in incoming {
                requests.append(Alert(id: "study.\(owner).new.\(row.id)", date: now, title: "新作业",
                                      body: row.course + " " + row.title, link: URL(string: "hunau://homework?id=\(row.id)")!))
            }
        }
        incoming = []
        for alert in requests {
            guard !Task.isCancelled else { return }
            if history[alert.id] == alert.date && pending.contains(where: { $0.identifier == alert.id }) { continue }
            let content = UNMutableNotificationContent()
            content.title = alert.title
            content.body = alert.body
            content.sound = .default
            content.userInfo = ["url": alert.link.absoluteString, "owner": owner]
            let delay = alert.date.timeIntervalSinceNow
            let trigger = delay > 1 ? UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false) : nil
            do {
                try await center.add(UNNotificationRequest(identifier: alert.id, content: content, trigger: trigger))
                guard !Task.isCancelled else { return }
                history[alert.id] = min(alert.date, trigger == nil ? now : alert.date)
            } catch { alertError = "系统未能安排部分提醒，请检查通知设置。" }
        }
        save("alerts", history)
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
