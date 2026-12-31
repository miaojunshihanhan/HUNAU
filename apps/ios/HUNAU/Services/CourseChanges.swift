import SwiftUI

struct CourseChange: Codable, Identifiable {
    var id = UUID()
    let rows: [Lesson]
    let target: Date?
    let node: Int?
    let room: String
    var range: ClosedRange<Date>? = nil
}

extension CoursePlan {
    var changeKey: String { "changes.\(CampusClock.format(start,"yyyy-MM-dd")).\(name)" }

    func dateOf(_ row: Lesson) -> Date { CampusClock.days((row.first-1)*7 + row.day-1, from: start) }

    func instances(_ row: Lesson) -> [Lesson] {
        (1...weeks).compactMap { w in
            guard (row.first...row.last).contains(w),
                  row.type == 0 || row.type == (w.isMultiple(of: 2) ? 2 : 1) else { return nil }
            var single = row
            single.first = w
            single.last = w
            single.type = 0
            return single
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
        // 先调课后停课，原始课次缺失时整条规则待处理，保留撤销入口。
        for rule in changes.filter({ $0.target != nil }) + changes.filter({ $0.target == nil }) {
            if let range = rule.range {
                let removed = source.subtracting(claimed).filter { range.contains(dateOf($0)) }
                let count = moved.count
                moved.removeAll { range.contains(dateOf($0.0)) }
                if removed.isEmpty && moved.count == count { pending.insert(rule.id) }
                claimed.formUnion(removed)
                continue
            }
            guard !rule.rows.isEmpty, rule.rows.allSatisfy({ source.contains($0) && !claimed.contains($0) }),
                  rule.target.map({ (1...weeks).contains(week($0)) }) ?? true else {
                pending.insert(rule.id)
                continue
            }
            claimed.formUnion(rule.rows)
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

extension Lesson {
    var slotTimes: String {
        guard let start = SchoolPeriod.school[node], let end = SchoolPeriod.school[endNode] else { return "" }
        return "\(start.startTime)–\(end.endTime)"
    }
}

extension CoursePlan {
    func adjustable(_ rules: [CourseChange]) -> [Lesson] {
        let current = adjusted(rules)
        let used = Set(rules.filter { !current.pending.contains($0.id) }.flatMap(\.rows))
        let active = Set(current.plan.lessons.flatMap(instances))
        var seen = Set<Lesson>()
        return lessons.flatMap(instances).filter {
            active.contains($0) && !used.contains($0) && seen.insert($0).inserted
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
    @State private var selected: Lesson?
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
    private func group(_ row: Lesson) -> Lesson {
        var course = row
        course.first = 1
        course.last = 1
        return course
    }
    private var courses: [Lesson] {
        var seen = Set<Lesson>()
        return available.map(group).filter { seen.insert($0).inserted }
    }
    private var originals: [Lesson] {
        batch == 1 ? available : available.filter { group($0) == selected }
    }
    private var weeks: [Int] { range ? allWeeks : Set(originals.map(\.first)).sorted() }
    private var weekdays: [Int] {
        range ? days : Set(originals.filter { $0.first == originalWeek }.map(\.day)).sorted()
    }
    private var start: Date { date(originalWeek,originalDay) }
    private var target: Date { date(targetWeek,targetDay) }
    private var draft: CourseChange {
        var rows = originals.filter { $0.first == originalWeek && $0.day == originalDay }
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
    private func resetSource() {
        originalWeek = weeks.contains(week) ? week : weeks.first ?? 1
        originalDay = weekdays.first ?? 1
        resetTarget()
    }
    private func prepare() {
        guard !records else { return }
        available = plan.adjustable(study.changes)
        selected = (available.first { $0.first == week } ?? available.first).map(group)
        resetSource()
    }
    private func choice<T: Hashable>(_ title: String, _ value: T, _ list: [T],
                                     _ format: (T) -> String, _ pick: @escaping (T) -> Void) -> some View {
        let labels = list.map(format)
        return Menu {
            ForEach(list.indices, id: \.self) { i in
                Button(labels[i]) { pick(list[i]) }
            }
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 5) {
                    Text(title).font(.caption).foregroundStyle(.secondary)
                    Text(format(value)).foregroundStyle(.primary).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 4)
                Image(systemName: "chevron.down").font(.caption)
            }.padding(12).overlay(RoundedRectangle(cornerRadius: 12).stroke(.secondary.opacity(0.4)))
        }
    }
    private func courseName(_ row: Lesson) -> String {
        guard courses.filter({ $0.name == row.name }).count > 1 else { return row.name }
        return "\(row.name) · \(dayName(row.day)) \(slot(row.node,row.length)) \(row.teacher) \(row.room)"
    }
    @ViewBuilder private var form: some View {
        CampusRecordTabs(folders: stop ? ["停一节课","日期范围"] : ["调一节课","调一天课"], selected: $batch)
            .onChange(of: batch) { _ in resetSource() }
        if weeks.isEmpty { Text("暂无课程") }
        else {
            if batch == 0, let course = selected {
                choice("课程",course,courses,courseName) { selected = $0; resetSource() }
            }
            HStack {
                choice(range ? "开始周次" : "原周次",originalWeek,weeks,weekName) {
                    originalWeek = $0
                    originalDay = weekdays.first ?? 1
                    resetTarget()
                }
                if batch == 0, let course = selected {
                    Text("\(dayName(course.day))  \(slot(course.node,course.length))").frame(maxWidth: .infinity)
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
                HStack {
                    choice(range ? "结束周次" : "新周次",targetWeek,allWeeks,weekName) { targetWeek = $0 }
                    choice(range ? "结束星期" : "新星期",targetDay,days,dayName) { targetDay = $0 }
                }
            }
            if !stop && batch == 0, let course = selected {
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

    private func preview(_ change: CourseChange) -> some View {
        VStack(alignment: .leading,spacing: 6) {
            if range && target < start { Text("结束时间早于开始时间") }
            else if change.rows.isEmpty { Text("暂无课程") }
            else {
                if !stop { Text("\(start.courseCaption) → \(target.courseCaption)").foregroundStyle(HUNAUColors.action) }
                ForEach(change.rows,id: \.self) { row in
                    summary(row)
                    if !stop && batch == 0 {
                        let to = plan.destination(row,change)
                        Text("→ 第\(to.first)周 \(dayName(to.day)) \(slot(to.node,to.length))").foregroundStyle(HUNAUColors.action)
                    }
                }
            }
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

