import Foundation

struct StudyAlertPlan {
    let owner: String
    let preferences: StudyPreferences
    let plan: CoursePlan?
    let homework: [Homework]

    struct Alert {
        let id: String
        let date: Date
        let title: String
        let body: String
        let link: URL
    }

    func alerts(at now: Date) -> [Alert] {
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

}
