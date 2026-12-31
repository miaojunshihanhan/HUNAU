import Foundation
import Combine
import WidgetKit
import BackgroundTasks
import UserNotifications
import UIKit

extension StudyCenter {
    func deliver() async {
        let pending = await center.pendingNotificationRequests()
        let delivered = await center.deliveredNotifications()
        guard !Task.isCancelled else { return }
        let now = Date()
        let active = client != nil && allowed
        let rows = active ? StudyAlertPlan(owner: owner, preferences: preferences, plan: plan, homework: homework).alerts(at: now) : []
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
                requests.append(StudyAlertPlan.Alert(id: "study.\(owner).new.\(row.id)", date: now, title: "新作业",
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

}
