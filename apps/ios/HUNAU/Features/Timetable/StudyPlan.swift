import Foundation
import Combine
import WidgetKit
import BackgroundTasks
import UserNotifications
import UIKit

extension StudyCenter {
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

    func restorePlan(_ source: CoursePlan?) {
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

    func publishWidget() {
        let group = UserDefaults(suiteName: CoursePlan.group)
        group?.set(client != nil, forKey: "signedIn")
        group?.set(plan.flatMap { try? JSONEncoder().encode($0) }, forKey: CoursePlan.widgetKey)
        WidgetCenter.shared.reloadAllTimelines()
    }

}
