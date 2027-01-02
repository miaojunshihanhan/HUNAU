import SwiftUI

struct CourseChange: Codable, Identifiable {
    var id = UUID()
    let rows: [Lesson]
    let target: Date?
    let node: Int?
    let room: String
    var range: ClosedRange<Date>? = nil
}

extension CourseOccurrence {
    func stopChange() -> CourseChange {
        CourseChange(rows: [lesson.inWeek(week)], target: nil, node: nil, room: "")
    }
}

extension Lesson {
    // 单次调整按实际周次匹配，不能保留原课程的周次范围或单双周限制。
    func inWeek(_ week: Int) -> Lesson {
        var single = self
        single.first = week
        single.last = week
        single.type = 0
        return single
    }
}

extension CoursePlan {
    var changeKey: String { "changes.\(CampusClock.format(start,"yyyy-MM-dd")).\(name)" }

    func dateOf(_ row: Lesson) -> Date { CampusClock.days((row.first-1)*7 + row.day-1, from: start) }

    func instances(_ row: Lesson) -> [Lesson] {
        (1...weeks).compactMap { w in
            guard (row.first...row.last).contains(w),
                  row.type == 0 || row.type == (w.isMultiple(of: 2) ? 2 : 1) else { return nil }
            return row.inWeek(w)
        }
    }

    func destination(_ row: Lesson, _ rule: CourseChange) -> Lesson {
        guard let date = rule.target else { return row }
        var next = row
        next.first = week(date)
        next.last = next.first
        let days = CampusClock.calendar.dateComponents([.day], from: start, to: date).day ?? 0
        next.day = days % 7 + 1
        next.node = rule.node ?? row.node
        if !rule.room.isEmpty { next.room = rule.room }
        return next
    }

    func adjusted(_ changes: [CourseChange]) -> (plan: CoursePlan, pending: Set<UUID>, conflicts: Set<UUID>) {
        guard !changes.isEmpty else { return (self, [], []) }
        let source = Set(lessons.flatMap(instances))
        var claimed = Set<Lesson>(), pending = Set<UUID>(), conflicts = Set<UUID>()
        var moved = [(Lesson, UUID)]()
        // 先调课后停课，每条记录匹配上一次调整后的实际课次。
        for rule in changes.filter({ $0.target != nil }) + changes.filter({ $0.target == nil }) {
            if let range = rule.range {
                let removed = source.subtracting(claimed).filter { range.contains(dateOf($0)) }
                let count = moved.count
                moved.removeAll { range.contains(dateOf($0.0)) }
                if removed.isEmpty && moved.count == count { pending.insert(rule.id) }
                claimed.formUnion(removed)
                continue
            }
            let original = Set(rule.rows).intersection(source).subtracting(claimed)
            let incoming = Set(rule.rows).subtracting(original)
            let indices = Set(moved.indices.filter { incoming.contains(moved[$0].0) })
            // 整天调课必须全部匹配，缺失前置调整时保留为待处理。
            guard !rule.rows.isEmpty, original.count + indices.count == rule.rows.count,
                  Set(indices.map { moved[$0].0 }) == incoming,
                  rule.target.map({ (1...weeks).contains(week($0)) }) ?? true else {
                pending.insert(rule.id)
                continue
            }
            claimed.formUnion(original)
            for i in indices.sorted(by: >) { moved.remove(at: i) }
            if rule.target != nil { moved += rule.rows.map { (destination($0,rule),rule.id) } }
        }
        let remaining = source.subtracting(claimed)
        for (index, pair) in moved.enumerated() {
            let (row,id) = pair
            func overlaps(_ other: Lesson) -> Bool {
                row.day == other.day && row.first == other.first && row.node <= other.endNode && other.node <= row.endNode
            }
            if remaining.contains(where: overlaps) || moved.indices.contains(where: { $0 != index && overlaps(moved[$0].0) }) {
                conflicts.insert(id)
            }
        }
        var plan = self
        plan.lessons = lessons.flatMap { row -> [Lesson] in
            let singles = instances(row)
            return claimed.isDisjoint(with: singles) ? [row] : singles.filter { !claimed.contains($0) }
        }
        plan.lessons += moved.map { $0.0 }
        return (plan,pending,conflicts)
    }
}

extension Date {
    var courseCaption: String {
        let day = CampusClock.calendar.component(.weekday, from: self)
        return CampusClock.format(self,"M月d日") + " 周" + ["日","一","二","三","四","五","六"][day-1]
    }
}

extension Array where Element == Lesson {
    // 只合并选择器中的名称，原始课次仍用于单次调停课。
    var courseNames: [String] {
        var seen = Set<String>()
        return map(\.choiceName).filter { seen.insert($0).inserted }
    }
}

extension Lesson {
    var choiceName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var slotTimes: String {
        guard let start = SchoolPeriod.school[node], let end = SchoolPeriod.school[endNode] else { return "" }
        return "\(start.startTime)–\(end.endTime)"
    }
}

extension CoursePlan {
    func adjustable(_ rules: [CourseChange]) -> [Lesson] {
        let current = adjusted(rules)
        var seen = Set<Lesson>()
        return current.plan.lessons.flatMap(instances).filter {
            seen.insert($0).inserted
        }.sorted { ($0.first,$0.day,$0.node) < ($1.first,$1.day,$1.node) }
    }
}

struct ChangeEditor: View {
    let plan: CoursePlan
    let week: Int
    let stop: Bool
    let records: Bool
    let save: ([CourseChange]) -> Void
    @EnvironmentObject private var study: StudyCenter
    @Environment(\.dismiss) private var dismiss
    @State private var batch = 0
    @State private var selected = ""
    @State private var session: Lesson?
    @State private var expanded: String?
    @State private var originalWeek = 1
    @State private var originalDay = 1
    @State private var targetWeek = 1
    @State private var targetDay = 1
    @State private var node = 0
    @State private var conflict = false
    @State private var available = [Lesson]()

    private var range: Bool { batch == 1 && stop }
    private var allWeeks: [Int] { Array(1...plan.weeks) }
    private var days: [Int] { Array(1...7) }
    private func dayName(_ day: Int) -> String { ["周一","周二","周三","周四","周五","周六","周日"][day-1] }
    private func weekName(_ w: Int) -> String { "第\(w)周" }
    private func slot(_ n: Int, _ length: Int) -> String {
        length == 1 ? "第\(n)节" : "第\(n)–\(n+length-1)节"
    }
    private func date(_ w: Int, _ d: Int) -> Date {
        CampusClock.days((w-1)*7+d-1, from: plan.start)
    }
    private var originals: [Lesson] {
        batch == 1 ? available : available.filter { $0.choiceName == selected }
    }
    private var sessions: [Lesson] { originals.filter { $0.first == originalWeek } }
    private var weeks: [Int] { range ? allWeeks : Set(originals.map(\.first)).sorted() }
    private var weekdays: [Int] {
        range ? days : Set(originals.filter { $0.first == originalWeek }.map(\.day)).sorted()
    }
    private var start: Date { date(originalWeek,originalDay) }
    private var target: Date { date(targetWeek,targetDay) }
    private var draft: CourseChange {
        var rows = sessions.filter { batch == 0 ? $0 == session : $0.day == originalDay }
        if range, let current = study.plan {
            rows = current.lessons.flatMap(current.instances).filter { plan.dateOf($0) >= start && plan.dateOf($0) <= target }
        }
        return CourseChange(rows: rows, target: stop ? nil : target,
                            node: batch == 0 && node != 0 && !stop ? node : nil, room: "",
                            range: range ? start...max(start,target) : nil)
    }
    private func resetTarget() {
        targetWeek = originalWeek
        targetDay = originalDay
        node = 0
    }
    private func resetSession() {
        session = batch == 0 ? sessions.first : nil
        originalDay = session?.day ?? weekdays.first ?? 1
        resetTarget()
    }
    private func resetSource() {
        expanded = nil
        originalWeek = weeks.contains(week) ? week : weeks.first ?? 1
        resetSession()
    }
    private func prepare() {
        guard !records else { return }
        available = plan.adjustable(study.changes)
        selected = (available.first { $0.first == week } ?? available.first)?.choiceName ?? ""
        resetSource()
    }
    private func choice<T: Hashable>(_ title: String, _ value: T, _ list: [T],
                                     _ format: (T) -> String, _ pick: @escaping (T) -> Void) -> some View {
        let labels = list.map(format)
        let open = expanded == title
        let accent = HUNAUColors.action
        let current = format(value)
        return VStack(spacing: 0) {
            Button {
                expanded = open ? nil : title
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 5) {
                        Text(title).font(.caption).foregroundStyle(accent)
                        Text(current).foregroundStyle(.primary)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: open ? "chevron.up" : "chevron.down").font(.caption).foregroundStyle(accent)
                }.padding(12).contentShape(Rectangle())
            }
            if open {
                ForEach(list.indices, id: \.self) { i in
                    let active = list[i] == value
                    Button {
                        expanded = nil
                        pick(list[i])
                    } label: {
                        Text(labels[i]).frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12).foregroundStyle(active ? Color.white : accent)
                            .background(active ? accent : accent.opacity(0.06))
                    }
                }
            }
        }
        .buttonStyle(.plain).multilineTextAlignment(.leading)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(accent.opacity(0.5)).allowsHitTesting(false))
    }
    private func sessionName(_ row: Lesson) -> String {
        let time = "\(dayName(row.day)) \(slot(row.node,row.length))"
        guard sessions.contains(where: { $0 != row && $0.day == row.day && $0.node == row.node }) else { return time }
        return [time,row.teacher,row.room].filter { !$0.isEmpty }.joined(separator: " · ")
    }
    @ViewBuilder private var form: some View {
        CampusRecordTabs(folders: stop ? ["停一节课","停几天课"] : ["调一节课","调一天课"], selected: $batch)
            .onChange(of: batch) { _ in resetSource() }
        if weeks.isEmpty { Text("暂无课程") }
        else {
            if batch == 0 {
                choice("课程",selected,available.courseNames,{ $0 }) { selected = $0; resetSource() }
            }
            HStack(alignment: .top) {
                choice(range ? "开始周次" : "原周次",originalWeek,weeks,weekName) {
                    originalWeek = $0
                    resetSession()
                }
                if batch == 0, let course = session {
                    if sessions.count > 1 {
                        choice("原课次",course,sessions,sessionName) {
                            session = $0
                            originalDay = $0.day
                            resetTarget()
                        }
                    } else {
                        Text(sessionName(course)).frame(maxWidth: .infinity)
                    }
                } else {
                    choice(range ? "开始星期" : "原星期",originalDay,weekdays,dayName) {
                        originalDay = $0
                        resetTarget()
                    }
                }
            }
            if !stop || range {
                Divider()
                Text(range ? "截至" : "调到").font(.headline)
                HStack(alignment: .top) {
                    choice(range ? "结束周次" : "新周次",targetWeek,allWeeks,weekName) { targetWeek = $0 }
                    choice(range ? "结束星期" : "新星期",targetDay,days,dayName) { targetDay = $0 }
                }
            }
            if !stop && batch == 0, let course = session {
                let starts = SchoolPeriod.school.keys.sorted().filter { n in
                    n != course.node && (n..<(n+course.length)).allSatisfy { SchoolPeriod.school[$0] != nil }
                }
                choice("新节次",node,[0]+starts,{ $0 == 0 ? "保持原节次" : slot($0,course.length) }) { node = $0 }
            }
            preview(draft)
        }
    }

    private func summary(_ row: Lesson) -> some View {
        Text("\(row.name) · 第\(row.first)周 \(dayName(row.day)) \(slot(row.node,row.length))").font(.subheadline)
    }

    private func timing(_ label: String, _ date: Date, _ row: Lesson? = nil) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.caption).foregroundStyle(.secondary)
            Text("\(weekName(plan.week(date))) · \(date.courseCaption)").font(.subheadline.bold())
            if let row { Text("\(slot(row.node,row.length))  \(row.slotTimes)").font(.subheadline) }
        }
    }

    private func preview(_ change: CourseChange) -> some View {
        let groups = Dictionary(grouping: change.rows, by: plan.dateOf)
        return VStack(alignment: .leading,spacing: 10) {
            if range && target < start { Text("结束时间早于开始时间") }
            else if let first = change.rows.first {
                if !stop {
                    timing("原时间",start,batch == 0 ? first : nil)
                    Divider()
                    timing("新时间",target,batch == 0 ? plan.destination(first,change) : nil)
                        .foregroundStyle(HUNAUColors.action)
                }
                if stop || batch == 1 {
                    Text((stop ? "停课" : "调课") + " · 共\(change.rows.count)次").font(.headline)
                    ForEach(groups.keys.sorted(),id: \.self) { day in
                        let rows = (groups[day] ?? []).sorted { $0.node < $1.node }

                        if stop {
                            Text("\(weekName(plan.week(day))) · \(day.courseCaption)")
                                .font(.subheadline.bold()).foregroundStyle(HUNAUColors.action)
                        }
                        ForEach(rows.indices,id: \.self) { i in
                            let row = rows[i]
                            VStack(alignment: .leading,spacing: 3) {
                                Text(row.choiceName).font(.body.weight(.medium))
                                Text("\(slot(row.node,row.length))  \(row.slotTimes)").font(.subheadline).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            } else { Text("暂无课程") }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(12)
            .background(HUNAUColors.action.opacity(0.07),in: RoundedRectangle(cornerRadius: 12))
    }

    private func commit(_ change: CourseChange) {
        save(study.changes + [change])
        dismiss()
    }

    var body: some View {
        let change = draft
        VStack(alignment: .leading,spacing: 16) {
            Label(records ? "调整记录" : stop ? "停课" : "调课",
                  systemImage: records ? "clock.arrow.circlepath" : stop ? "pause.circle" : "arrow.left.arrow.right")
                .font(.title2.bold())
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if records { history } else { form }
                }
            }
            HStack {
                Spacer()
                Button(records ? "完成" : "取消") { dismiss() }.padding(.horizontal,8)
                if !records {
                    Button("保存调整") {
                        if plan.adjusted(study.changes + [change]).conflicts.contains(change.id) { conflict = true }
                        else { commit(change) }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(change.rows.isEmpty || (!stop && start == target && change.node == nil))
                }
            }
        }
        .padding(20).tint(HUNAUColors.action).hunauBackground()
        .onAppear { prepare() }
        .alert("上课时间冲突",isPresented: $conflict) {
            Button("取消",role: .cancel) {}
            Button("保存调整") { commit(change) }
        } message: { Text("目标节次已有课程，保存后会同时保留。") }
    }

    @ViewBuilder private var history: some View {
        let result = plan.adjusted(study.changes)
        if study.changes.isEmpty { Text("暂无调整") }
        ForEach(Array(study.changes.reversed())) { rule in
            VStack(alignment: .leading,spacing: 10) {
                let state = result.pending.contains(rule.id) ? "待处理" : result.conflicts.contains(rule.id) ? "时间冲突" : "已生效"
                Text((rule.target == nil ? "停课" : "调课") + " · " + state).foregroundStyle(HUNAUColors.action)
                if let range = rule.range { Text("\(range.lowerBound.courseCaption) 至 \(range.upperBound.courseCaption)") }
                ForEach(rule.rows,id: \.self) { row in
                    summary(row)
                    if rule.target != nil {
                        Label("调整后", systemImage: "arrow.down").font(.caption)
                        summary(plan.destination(row,rule))
                    }
                }
                Button("撤销调整") { save(study.changes.filter { $0.id != rule.id }) }
            }.padding().campusGlass()
        }
    }
}

