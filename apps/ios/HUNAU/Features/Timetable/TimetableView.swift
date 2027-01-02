import SwiftUI
import UniformTypeIdentifiers

struct TimetableView: View {
    let client: ServiceClient
    @EnvironmentObject private var study: StudyCenter
    @State private var week = 1
    @State private var detail: CourseOccurrence?
    @State private var options: Option?
    @State private var filePicker = false
    @State private var progress: Int?
    @State private var error: String?
    @State private var feedback: CampusFeedback?
    @State private var importing = false
    @State private var palette = [String: Int]()

    private enum Option: String, Identifiable {
        case move, stop, history, reminders, add, widget
        var id: String { rawValue }
    }

    var body: some View {
        VStack(spacing: 8) {
            TimelineView(.periodic(from: .now, by: 60)) { context in
                VStack(spacing: 8) {
                    header(context.date)
                    if let progress { ProgressView("正在导入  \(progress) / 20 周", value: Double(progress), total: 20).padding(.horizontal) }
                    if let plan = study.plan {
                        TabView(selection: $week) {
                            ForEach(1...plan.weeks, id: \.self) { number in
                                WeekGrid(plan: plan, number: number, now: context.date, palette: palette) { detail = $0 }
                                    .tag(number)
                            }
                        }
                        .tabViewStyle(.page(indexDisplayMode: .never))
                    } else {
                        Spacer()
                        Image(systemName: "calendar.badge.plus").font(.largeTitle)
                        Text("尚未导入课表")
                        importButtons.padding(.horizontal, 24)
                        Spacer()
                    }
                }
            }
        }
        .onAppear { resetWeek() }
        .onChange(of: study.link) { _ in openLink() }
        .task(id: importing) {
            guard importing else { return }
            defer { progress = nil; importing = false }
            do {
                let plan = try await AcademicGateway(client: client).term { count in progress = count }
                try Task.checkCancellation()
                try save(plan)
            } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
        }
        .fileImporter(isPresented: $filePicker, allowedContentTypes: [.data]) { result in
            do {
                let url = try result.get()
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                let handle = try FileHandle(forReadingFrom: url)
                defer { try? handle.close() }
                guard let data = try handle.read(upToCount: 2_000_001), data.count <= 2_000_000,
                      let raw = String(data: data, encoding: .utf8) else { throw CampusError.invalidResponse }
                try save(CoursePlan.wakeUp(raw))
            } catch { self.error = "无法读取此文件，请选择 WakeUp 导出的 .wakeup_schedule 文件。" }
        }
        .overlay {
            if let detail {
                ZStack {
                    Color.black.opacity(0.32).ignoresSafeArea().onTapGesture { self.detail = nil }
                    CourseDetail(row: detail, stop: {
                        applyChanges(study.changes + [detail.stopChange()])
                        self.detail = nil
                    }, close: { self.detail = nil })
                }
            }
        }
        .onChange(of: error) { message in
            if let message { feedback = CampusFeedback(message,.failure); error = nil }
        }
        .campusFeedback($feedback)
        .sheet(item: $options) { option in
            switch option {
            case .move, .stop, .history:
                if let source = study.original {
                    ChangeEditor(plan: source, week: week, stop: option == .stop, records: option == .history, save: applyChanges)
                }
            case .reminders: ReminderSettings(course: true, draft: study.preferences)
            case .add:
                CourseEditor(existing: study.original, week: week) { plan in
                    do { try save(plan, manual: true) } catch { self.error = error.localizedDescription }
                }
            case .widget:
                CampusDetailSheet(title: "添加桌面卡片") {
                    List {
                        Text("长按主屏幕空白处，选择添加小组件，搜索 HUNAU，再选择「今日课程」或「本周课表」。")
                        Text("小组件在跨日、上课、下课时更新，实际刷新时机由 iOS 决定。").font(.footnote)
                    }
                }
            }
        }
    }

    private func applyChanges(_ rules: [CourseChange]) {
        study.adjust(rules, for: client.session)
        palette = study.plan?.palette() ?? [:]
    }

    private func resetWeek() {
        palette = study.plan?.palette() ?? [:]
        if let plan = study.plan {
            let current = plan.week(Date())
            week = (1...plan.weeks).contains(current) ? current : 1
        }
        openLink()
    }
    private func openLink() {
        guard let link = study.link, link.host == "course" else { return }
        study.link = nil
        guard let plan = study.plan else { return }
        let target = Int(link.parameter("week") ?? "") ?? plan.week(Date())
        week = min(plan.weeks, max(target, 1))
        detail = plan.occurrences(week).first { $0.id == link.parameter("id") }
    }
    private func save(_ plan: CoursePlan, manual: Bool = false) throws {
        let shown = week
        try study.savePlan(plan, for: client.session, manual: manual)
        error = nil
        resetWeek()
        if manual { week = min(shown, plan.weeks) }
    }

    private var importButtons: some View {
        Group {
            Button("从教务导入") { error = nil; progress = 0; importing = true }
            Button("从 WakeUp 课程表备份导入") { filePicker = true }
        }.disabled(importing)
    }

    private func header(_ today: Date) -> some View {
        HStack {
            Button {
                if let plan = study.plan, (1...plan.weeks).contains(plan.week(today)) {
                    withAnimation { week = plan.week(today) }
                }
            } label: {
                VStack(alignment: .leading) {
                    Text(CampusClock.format(today, "yyyy/M/d")).font(HUNAUTypography.titleLarge)
                    if let plan = study.plan {
                        let current = plan.week(today)
                        let note = current < 1 ? "学期未开始" : current > plan.weeks ? "学期已结束" :
                            current == week ? "" : "今天是第\(current)周"
                        Text("第\(week)周　\(note)").font(.footnote)
                    }
                }
            }.buttonStyle(CampusPressStyle())
            Spacer()
            Menu {
                Section("上次导入  " + study.imported.or("尚未导入")) { importButtons }
            } label: {
                Path { path in
                    path.move(to: CGPoint(x: 12, y: 3))
                    path.addLine(to: CGPoint(x: 12, y: 15))
                    path.move(to: CGPoint(x: 7, y: 10))
                    path.addLine(to: CGPoint(x: 12, y: 15))
                    path.addLine(to: CGPoint(x: 17, y: 10))
                    path.move(to: CGPoint(x: 5, y: 20))
                    path.addLine(to: CGPoint(x: 19, y: 20))
                }
                .stroke(Color.black, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                .frame(width: 24, height: 24)
                .frame(width: 48, height: 48)
                .contentShape(Rectangle())
            }
            .accessibilityLabel("导入课表")
            Menu {
                Button { options = .move } label: { Label("调课", systemImage: "arrow.left.arrow.right") }
                    .disabled(study.original == nil || importing)
                Button { options = .stop } label: { Label("停课", systemImage: "pause.circle") }
                    .disabled(study.original == nil || importing)
                if !study.changes.isEmpty {
                    Button { options = .history } label: { Label("调整记录", systemImage: "clock.arrow.circlepath") }
                }
                Button("课程通知") { options = .reminders }
                Button("添加桌面卡片") { options = .widget }
                Button("手动添加课程") { options = .add }.disabled(importing)
            } label: { Image(systemName: "ellipsis.circle").frame(width: 44, height: 48) }
            .accessibilityLabel("更多选项")
        }.padding(.horizontal, 16)
    }
}

private struct WeekGrid: View {
    let plan: CoursePlan
    let number: Int
    let now: Date
    let palette: [String: Int]
    let open: (CourseOccurrence) -> Void
    private let rail: CGFloat = 34
    private let times = SchoolPeriod.school

    var body: some View {
        let rows = plan.occurrences(number)
        let groups = CoursePlan.blocks(rows)
        let count = max(10, rows.map { $0.lesson.endNode }.max() ?? 0)
        let monday = CampusClock.days((number - 1) * 7, from: plan.start)
        let today = CampusClock.calendar.startOfDay(for: now)
        return GeometryReader { geometry in
            let width = max(1, (geometry.size.width - rail) / 7)
            let y = offsets(groups, count: count, width: width)
            VStack(spacing: 6) {
                HStack(spacing: 0) {
                    Color.clear.frame(width: rail, height: 36)
                    ForEach(0..<7, id: \.self) { index in
                        let day = CampusClock.days(index, from: monday)
                        VStack(spacing: 3) {
                            Text(String(Array("一二三四五六日")[index])).font(.subheadline.bold())
                            Text(CampusClock.format(day, "M/d")).font(.system(size: 10))
                        }
                        .frame(width: width, height: 40)
                        .foregroundStyle(day == today ? HUNAUColors.primary : HUNAUColors.onSurfaceVariant)
                        .background(HUNAUColors.primary.opacity(day == today ? 0.11 : 0), in: RoundedRectangle(cornerRadius: 9))
                    }
                }
                ScrollView {
                    ZStack(alignment: .topLeading) {
                        ForEach(1...count, id: \.self) { n in
                            VStack(spacing: 2) {
                                Text("\(n)").font(.subheadline.bold()).foregroundStyle(HUNAUColors.primary)
                                if let slot = times[n] {
                                    Text(slot.startTime)
                                    Text(slot.endTime)
                                }
                            }
                            .font(.system(size: 10))
                            .frame(width: rail, height: y[n] - y[n-1]).offset(y: y[n-1])
                        }
                        ForEach(groups.indices, id: \.self) { index in
                            let group = groups[index]
                            let first = group[0].lesson
                            let end = group.map { $0.lesson.endNode }.max() ?? first.endNode
                            let height = (y[end] - y[first.node - 1]) / CGFloat(group.count)
                            VStack(spacing: 0) {
                                ForEach(group) { row in
                                    tile(row, width: width, height: height)
                                }
                            }.offset(x: rail + CGFloat(first.day - 1) * width, y: y[first.node - 1])
                        }
                        if plan.week(today) == number {
                            ForEach(1...count, id: \.self) { n in
                                if let slot = times[n], let start = slot.instant(slot.startTime, on: today),
                                   let end = slot.instant(slot.endTime, on: today), start <= now && now < end {
                                    let day = CampusClock.calendar.dateComponents([.day], from: monday, to: today).day ?? 0
                                    let ratio = CGFloat(now.timeIntervalSince(start) / end.timeIntervalSince(start))
                                    Rectangle().fill(HUNAUColors.failure).frame(width: width, height: 2)
                                        .offset(x: rail + CGFloat(day) * width, y: y[n-1] + ratio * (y[n] - y[n-1]))
                                        .allowsHitTesting(false)
                                }
                            }
                        }
                    }.frame(width: geometry.size.width, height: y[count], alignment: .topLeading)
                }
            }
        }.padding(.horizontal, 6)
    }

    private func offsets(_ groups: [[CourseOccurrence]], count: Int, width: CGFloat) -> [CGFloat] {
        var heights = Array(repeating: CGFloat(68), count: count)
        for group in groups {
            let start = group[0].lesson.node - 1
            let end = group.map { $0.lesson.endNode }.max() ?? start + 1
            let needed = group.map { row -> CGFloat in
                let lesson = row.lesson
                let chars = max(1, Int((width - 6) / 12))
                let lines = [lesson.name, lesson.room.isEmpty ? "" : "@" + lesson.room, lesson.teacher]
                    .reduce(0) { $0 + ($1.count + chars - 1) / chars }
                return CGFloat(lines * 16 + 16)
            }.max() ?? 68
            let extra = needed * CGFloat(group.count) - heights[start..<end].reduce(0, +)
            if extra > 0 {
                for n in start..<end { heights[n] += ceil(extra / CGFloat(end - start)) }
            }
        }
        var y: [CGFloat] = [0]
        for height in heights { y.append((y.last ?? 0) + height) }
        return y
    }

    private func tile(_ row: CourseOccurrence, width: CGFloat, height: CGFloat) -> some View {
        let lesson = row.lesson
        let colors = CoursePlan.colors[palette[lesson.name] ?? 0]
        return Button { open(row) } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(lesson.name).bold()
                if !lesson.room.isEmpty { Text("@\(lesson.room)") }
                if !lesson.teacher.isEmpty { Text(lesson.teacher).font(.system(size: 11)).padding(.top, 2) }
            }
            .font(.system(size: 12)).foregroundStyle(Color(hex: colors.1))
            .padding(.horizontal, 2).padding(.vertical, 4)
            .frame(width: max(1, width - 2), height: height - 2, alignment: .topLeading)
            .background(Color(hex: colors.0), in: RoundedRectangle(cornerRadius: 7))
            .padding(1)
        }.buttonStyle(CampusPressStyle(radius: 7))
    }
}

private struct CourseDetail: View {
    let row: CourseOccurrence
    let stop: () -> Void
    let close: () -> Void
    var body: some View {
        let lesson = row.lesson
        CampusDialogCard {
            VStack(alignment: .leading, spacing: 14) {
                ViewThatFits(in: .vertical) {
                    info(lesson).fixedSize(horizontal: false, vertical: true)
                    ScrollView { info(lesson) }
                }
                HStack(spacing: 24) {
                    Spacer()
                    Button("停课", role: .destructive, action: stop).tint(.red)
                    Button("关闭", action: close)
                }
            }
        }
    }
    private func info(_ lesson: Lesson) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(lesson.name).font(.title2.bold())
            Label("\(row.date.courseCaption)  第\(lesson.node)–\(lesson.endNode)节  \(lesson.slotTimes)", systemImage: "clock")
            Label(lesson.room.isEmpty ? "地点待定" : lesson.room, systemImage: "mappin.and.ellipse")
            Label(lesson.teacher.isEmpty ? "老师待定" : lesson.teacher, systemImage: "person")
        }
    }
}

private struct CourseEditor: View {
    let existing: CoursePlan?
    let week: Int
    let save: (CoursePlan) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var lesson = Lesson(name: "")
    @State private var start = CampusClock.calendar.startOfDay(for: Date())
    @State private var weeks = 20
    @State private var name = "我的课表"

    var body: some View {
        let invalid = !lesson.valid || lesson.last > weeks ||
            (existing == nil && CampusClock.calendar.component(.weekday, from: start) != 2)
        CampusDetailSheet(title: "手动添加课程", closeTitle: "取消", confirmDisabled: invalid, onConfirm: {
            var plan = existing ?? CoursePlan(name: name, start: CampusClock.calendar.startOfDay(for: start), weeks: weeks, lessons: [])
            if !plan.lessons.contains(lesson) { plan.lessons.append(lesson) }
            save(plan)
            dismiss()
        }) {
            List {
                if existing == nil {
                    Section("学期") {
                        TextField("学期名称", text: $name)
                        DatePicker("第一周周一", selection: $start, displayedComponents: .date)
                        Stepper("共 \(weeks) 周", value: $weeks, in: 1...100)
                        if CampusClock.calendar.component(.weekday, from: start) != 2 { Text("请选择星期一").foregroundStyle(.red) }
                    }
                }
                Section("课程信息") {
                    TextField("课程名称", text: $lesson.name)
                    TextField("教室", text: $lesson.room)
                    TextField("教师", text: $lesson.teacher)
                    Picker("星期", selection: $lesson.day) {
                        ForEach(1...7, id: \.self) { day in Text("周" + String(Array("一二三四五六日")[day - 1])).tag(day) }
                    }
                    Stepper("第 \(lesson.node) 节开始", value: $lesson.node, in: 1...50)
                    Stepper("连续 \(lesson.length) 节", value: $lesson.length, in: 1...(51 - lesson.node))
                }
                Section("周次") {
                    Stepper("第 \(lesson.first) 周开始", value: $lesson.first, in: 1...weeks)
                    Stepper("第 \(lesson.last) 周结束", value: $lesson.last, in: lesson.first...max(lesson.first, weeks))
                    Picker("重复", selection: $lesson.type) {
                        Text("每周").tag(0)
                        Text("单周").tag(1)
                        Text("双周").tag(2)
                    }.pickerStyle(.segmented)
                }
            }
        }
        .environment(\.calendar, CampusClock.calendar).environment(\.timeZone, CampusClock.calendar.timeZone)
        .onAppear {
            let offset = (CampusClock.calendar.component(.weekday, from: start) + 5) % 7
            start = CampusClock.days(-offset, from: start)
            weeks = existing?.weeks ?? 20
            lesson.first = week
            lesson.last = weeks
        }
        .onChange(of: weeks) { value in lesson.first = min(lesson.first, value); lesson.last = value }
        .onChange(of: lesson.first) { value in lesson.last = max(lesson.last, value) }
        .onChange(of: lesson.node) { value in lesson.length = min(lesson.length, 51 - value) }
    }
}
