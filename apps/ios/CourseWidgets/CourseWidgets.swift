import SwiftUI
import WidgetKit

@main
struct CampusWidgets: WidgetBundle {
    var body: some Widget {
        TodayWidget()
        WeekWidget()
    }
}

private struct TodayWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "HUNAU.Today", provider: CourseProvider()) { entry in
            CourseWidgetView(entry: entry, weekly: false)
        }
        .configurationDisplayName("今日课程")
        .description("查看今天的课程、教室和上课状态。")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}

private struct WeekWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "HUNAU.Week", provider: CourseProvider()) { entry in
            CourseWidgetView(entry: entry, weekly: true)
        }
        .configurationDisplayName("本周课表")
        .description("按大节查看本周课程。")
        .supportedFamilies([.systemLarge, .systemExtraLarge])
    }
}

private struct CourseEntry: TimelineEntry {
    let date: Date
    let signedIn: Bool
    let plan: CoursePlan?
    var week: Int { plan?.week(date) ?? 0 }
    var rows: [CourseOccurrence] { plan?.occurrences(week) ?? [] }
    var message: String? {
        if !signedIn { return "登录后查看课程" }
        guard let plan else { return "点击导入课表" }
        return (1...plan.weeks).contains(week) ? nil : "当前不在学期内"
    }
}

private struct CourseProvider: TimelineProvider {
    func placeholder(in context: Context) -> CourseEntry {
        CourseEntry(date: Date(), signedIn: true, plan: nil)
    }
    private func current() -> CourseEntry {
        let shared = UserDefaults(suiteName: CoursePlan.group)
        let plan = shared?.data(forKey: CoursePlan.widgetKey).flatMap { try? JSONDecoder().decode(CoursePlan.self, from: $0) }
        return CourseEntry(date: Date(), signedIn: shared?.bool(forKey: "signedIn") ?? false, plan: plan)
    }
    func getSnapshot(in context: Context, completion: @escaping (CourseEntry) -> Void) {
        completion(current())
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<CourseEntry>) -> Void) {
        let entry = current()
        let tomorrow = CampusClock.days(1, from: CampusClock.calendar.startOfDay(for: entry.date))
        var dates: Set<Date> = [entry.date, tomorrow]
        for row in entry.rows {
            for point in [row.start, row.end].compactMap({ $0 }) where point > entry.date && point < tomorrow {
                dates.insert(point)
            }
        }
        let snapshots = dates.sorted().map { CourseEntry(date: $0, signedIn: entry.signedIn, plan: entry.plan) }
        completion(Timeline(entries: snapshots, policy: .atEnd))
    }
}

private struct CourseWidgetView: View {
    let entry: CourseEntry
    let weekly: Bool
    @Environment(\.widgetFamily) private var family
    private let green = Color(red: 0.086, green: 0.34, blue: 0.27)
    private let paper = Color(red: 0.97, green: 0.98, blue: 0.96)
    private var day: Int { (CampusClock.calendar.component(.weekday, from: entry.date) + 5) % 7 + 1 }

    var body: some View {
        if #available(iOS 17.0, *) {
            content.containerBackground(for: .widget) { paper }
        } else {
            content.padding(12).background(paper)
        }
    }

    private var content: some View {
        let rows = entry.rows
        let palette = entry.plan?.palette() ?? [:]
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(weekly ? "本周课表" : "今日课程")
                Spacer()
                if weekly && entry.message == nil { Text("第\(entry.week)周") }
                else { Text(CampusClock.format(entry.date, "M/d") + "  周" + String(Array("一二三四五六日")[day-1])) }
            }.font(.headline)
            if let message = entry.message { Text(message) }
            else if weekly { grid(rows, palette: palette) }
            else { agenda(rows, palette: palette) }
        }
        .foregroundStyle(green)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .widgetURL(URL(string: "hunau://course?week=\(entry.week)"))
        .privacySensitive()
    }

    private func color(_ value: UInt32) -> Color {
        Color(red: Double(value >> 16) / 255, green: Double((value >> 8) & 255) / 255, blue: Double(value & 255) / 255)
    }
    private func label(_ node: Int) -> String {
        let n = (node + 1) / 2
        return (n <= 10 ? String(Array("一二三四五六七八九十")[n - 1]) : "\(n)") + "大"
    }
    private func state(_ row: CourseOccurrence, next: CourseOccurrence?) -> String {
        guard let start = row.start, let end = row.end else { return "" }
        if end <= entry.date { return "已结束" }
        if start <= entry.date { return "上课中" }
        return next?.id == row.id ? "下一节" : ""
    }

    @ViewBuilder private func agenda(_ all: [CourseOccurrence], palette: [String: Int]) -> some View {
        let rows = all.filter { CampusClock.calendar.isDate($0.date, inSameDayAs: entry.date) }
            .sorted { ($0.start ?? .distantFuture) < ($1.start ?? .distantFuture) }
        let next = rows.first { ($0.start ?? .distantPast) > entry.date }
        let limit = family == .systemMedium ? 2 : 6
        let first = rows.firstIndex { ($0.end ?? .distantFuture) > entry.date } ?? rows.count
        let offset = min(first, max(0, rows.count - limit))
        if rows.isEmpty { Text("今天没有课程") }
        ForEach(Array(rows.dropFirst(offset).prefix(limit))) { row in
            let lesson = row.lesson
            let tint = CoursePlan.colors[palette[lesson.name] ?? 0]
            Link(destination: row.url) {
                HStack {
                    VStack {
                        if let start = row.start, let end = row.end {
                            Text("\(CampusClock.format(start, "HH:mm"))–\(CampusClock.format(end, "HH:mm"))")
                        } else { Text(label(lesson.node)) }
                        Text(state(row, next: next)).bold()
                    }
                    .font(.system(size: 11)).frame(width: 86, height: 40)
                    .background(color(tint.0), in: RoundedRectangle(cornerRadius: 8))
                    VStack(alignment: .leading, spacing: 3) {
                        Text(lesson.name).font(.subheadline.bold())
                        Text([lesson.room,lesson.teacher].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption)
                    }
                }
                .foregroundStyle(color(tint.1)).lineLimit(1)
                .opacity((row.end ?? .distantFuture) <= entry.date ? 0.55 : 1)
            }
        }
    }

    private func bands(_ rows: [CourseOccurrence]) -> [[CourseOccurrence]] {
        var groups = [[CourseOccurrence]]()
        var end = 0
        for row in rows.sorted(by: { $0.lesson.node < $1.lesson.node }) {
            if row.lesson.node > end { groups.append([]) }
            groups[groups.count - 1].append(row)
            end = max(end, (row.lesson.endNode + 1) / 2 * 2)
        }
        return groups
    }

    @ViewBuilder private func grid(_ rows: [CourseOccurrence], palette: [String: Int]) -> some View {
        let groups = bands(rows)
        if groups.isEmpty { Text("本周没有课程") }
        else {
            HStack(spacing: 2) {
                Color.clear.frame(width: 20, height: 16)
                ForEach(1...7, id: \.self) { n in
                    Text(String(Array("一二三四五六日")[n - 1])).font(.caption.bold())
                        .frame(maxWidth: .infinity)
                        .background(green.opacity(day == n ? 0.16 : 0), in: Capsule())
                }
            }
            ForEach(groups.indices, id: \.self) { index in
                let group = groups[index]
                let start = label(group[0].lesson.node)
                let end = label(group.map { $0.lesson.endNode }.max() ?? 1)
                HStack(spacing: 2) {
                    Text(start == end ? start : "\(start)\n至\n\(end)").frame(width: 20)
                    ForEach(1...7, id: \.self) { n in
                        VStack(spacing: 1) {
                            ForEach(group.filter { $0.lesson.day == n }) { row in
                                let lesson = row.lesson
                                let tint = CoursePlan.colors[palette[lesson.name] ?? 0]
                                Link(destination: row.url) {
                                    Text(lesson.name + (lesson.room.isEmpty ? "" : "\n@" + lesson.room))
                                        .minimumScaleFactor(0.72)
                                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                                        .foregroundStyle(color(tint.1))
                                        .background(color(tint.0), in: RoundedRectangle(cornerRadius: 5))
                                }
                            }
                        }.frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                }.font(.system(size: 10, weight: .medium))
            }
        }
    }
}
