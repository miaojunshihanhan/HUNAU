import Foundation
import Combine
import WidgetKit
import BackgroundTasks
import UserNotifications
import UIKit

extension StudyCenter {
    func refresh(force: Bool) async {
        let active = client?.session
        if let refreshTask { await refreshTask.value; return }
        if !force {
            await reconcile()
            guard active === client?.session else { return }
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

}
