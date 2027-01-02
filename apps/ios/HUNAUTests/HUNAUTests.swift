import Foundation
import Testing
@testable import HUNAU

@MainActor
struct HUNAUTests {
    @Test func moveAgainThenStopAndUndo() throws {
        let start = try #require(CampusClock.date("2026-09-07"))
        let plan = CoursePlan(name: "秋", start: start, weeks: 3, lessons: [Lesson(name: "数学", last: 1)])
        let first = CourseChange(rows: plan.adjustable([]), target: CampusClock.days(8, from: start), node: 5, room: "B")
        let current = try #require(plan.adjustable([first]).first)
        #expect(current.first == 2 && current.day == 2 && current.node == 5)
        let day = CourseChange(rows: [current], target: CampusClock.days(16, from: start), node: nil, room: "")
        let next = try #require(plan.adjustable([first,day]).first)
        #expect(next.first == 3 && next.day == 3 && next.room == "B")
        let detail = try #require(plan.adjusted([first,day]).plan.occurrences(3).first)
        let stop = detail.stopChange()
        #expect(stop.rows == [next])
        #expect(plan.adjustable([first,day,stop]).isEmpty)
        #expect(plan.adjustable([first,day]) == [next])
        #expect(plan.adjusted([day]).pending.contains(day.id))
    }

    @Test func uniqueCourseNamesKeepSeparateSessions() throws {
        let start = try #require(CampusClock.date("2026-09-07"))
        let plan = CoursePlan(name: "秋", start: start, weeks: 1,
                              lessons: [Lesson(name: "数学"), Lesson(name: " 数学 ", node: 4)])
        let rows = plan.adjustable([])
        #expect(rows.courseNames == ["数学"])
        let second = try #require(rows.last)
        let stop = CourseChange(rows: [second], target: nil, node: nil, room: "")
        #expect(plan.adjustable([stop]).map(\.node) == [1])
    }

    @Test func localAdjustmentsPreserveOriginalAndDetectConflicts() throws {
        let start = try #require(CampusClock.date("2026-09-07"))
        let lesson = Lesson(name: "示例课程", last: 2)
        let plan = CoursePlan(name: "秋", start: start, weeks: 2, lessons: [lesson])
        let rows = plan.instances(lesson)
        let move = CourseChange(rows: [rows[0]], target: CampusClock.days(7, from: start), node: 1, room: "新教室")
        let stop = CourseChange(rows: [rows[1]], target: nil, node: nil, room: "")
        #expect(plan.adjusted([move]).conflicts.contains(move.id))
        var holiday = stop
        let date = CampusClock.days(7,from: start)
        holiday.range = date...date
        #expect(plan.adjusted([holiday,move]).plan.occurrences(2).isEmpty)
        let result = plan.adjusted([stop,move])
        #expect(result.plan.occurrences(1).isEmpty)
        #expect(result.plan.occurrences(2).first?.lesson.room == "新教室")
        #expect(plan.adjusted([]).plan.lessons == [lesson])
    }

    @Test func doorCardRetriesStaleHomeAndDecodesUnpaddedPNG() async throws {
        let stale = try #require(URL(string: "https://fin-serv.hunau.edu.cn/home/openHomePage?openid=old"))
        let cookie = CampusCookie(name: "_uid", value: "123", domain: "chaoxing.com")
        let session = CampusSession(account: "test", snapshot: CampusSessionSnapshot(account: "test", cookies: [cookie], home: stale))
        let fixture = CardTransport()
        let client = ServiceClient(session: session, coordinator: CampusSessionCoordinator(), transport: fixture)
        let (data, _) = try await client.doorCard()
        #expect(data.base64EncodedString() == CardTransport.png)
        let home = await session.home
        #expect(home?.parameter("openid") == "new")
        let requests = await fixture.requests
        #expect(requests.map { $0.url?.lastPathComponent } == ["openHomePage", "authorize", "openHomePage", "openVirtualcard"])
        #expect(requests.allSatisfy { $0.value(forHTTPHeaderField: "User-Agent") == CampusHTTPDefaults.userAgent })
        #expect(requests.allSatisfy { $0.cachePolicy == .reloadIgnoringLocalCacheData })
        #expect(requests.last?.value(forHTTPHeaderField: "Referer") == home?.absoluteString)
    }

    @Test func slowDesktopShowsMobileThenUpgrades() async throws {
        let cookies = [
            CampusCookie(name: "_uid", value: "123", domain: "chaoxing.com"),
            CampusCookie(name: "wengine_vpn_ticketwebvpn_hunau_edu_cn", value: "test", domain: "webvpn.hunau.edu.cn")
        ]
        let session = CampusSession(account: "test", snapshot: CampusSessionSnapshot(account: "test", cookies: cookies))
        let fixture = ScoreRecoveryTransport(failures: 0, holdDesktop: true)
        let client = ServiceClient(session: session, coordinator: CampusSessionCoordinator(), transport: fixture)
        let model = ScoreModel()
        await model.prepare(client)
        let before = await fixture.desktopReads
        #expect(before == 0)
        let loading = Task { await model.load(client, exam: false) }
        defer { loading.cancel() }
        for _ in 0..<60 {
            if !model.grades.isEmpty { break }
            try await Task.sleep(for: .milliseconds(50))
        }
        #expect(model.grades.first?.score == "90")
        #expect(model.busy && !model.showProgress)
        #expect(model.transcript == nil)
        await fixture.releaseDesktop()
        await loading.value
        #expect(model.grades.first?.usual == "98")
        #expect(!model.waiting)
        let reads = await fixture.mobileReads
        #expect(reads == 1)
    }

    @Test func scoreCacheIsAccountScopedAndKeepsOriginalTime() throws {
        let suite = UUID().uuidString
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = UserDefaultsCampusLocalStore(defaults: defaults)
        let repository = ScoreRepository()
        #expect(repository.bind(store, account: "A") == nil)
        let stamp = Date(timeIntervalSince1970: 1234)
        let grade = Grade(fields: ["课程名称":"示例", "开课学期":"1", "平时成绩":"90"])
        repository.persist(Transcript(grades: [grade], summary: ["平均成绩":"92"]), stamp: stamp)
        let model = ScoreModel()
        model.restore(store, account: "A")
        #expect(model.lastDesktop == stamp)
        #expect(model.grades.first?.usual == "90")
        #expect(model.transcript?.summary["平均成绩"] == "92")
        let other = ScoreModel()
        other.restore(store, account: "B")
        #expect(other.transcript == nil)
    }

    @Test func previewExcludesFutureTerms() {
        let choices = ["3","2","1"].map { Semester(id: $0, name: $0, current: $0 == "2") }
        #expect(ScoreRepository.mobileTerms(choices).map(\.id) == ["2","1"])
        let model = ScoreModel()
        model.selected = "1"
        model.apply(Transcript(grades: choices.map {
            Grade(fields: ["开课学期":$0.id])
        }, summary: [:]))
        #expect(model.selected == "3")
    }

    @Test func signOnceAndReadBackOnTimeout() async throws {
        for outcome in ["success", "rejected", "timeout"] {
            let fixture = SeatSignTransport(outcome)
            let session = CampusSession(account: "test", snapshot: CampusSessionSnapshot(account: "test", cookies: []))
            let client = ServiceClient(session: session, coordinator: CampusSessionCoordinator(), transport: fixture)
            let model = LibraryModel(client)
            let row = LibraryItem(["id":"1", "roomId":"1", "seatNum":"01", "status":"0"])
            model.current = [row]
            model.history = [row]
            model.action(row, "sign", "签到")
            #expect(!model.writing)
            model.history = nil
            model.action(row, "sign", "签到")
            model.action(row, "sign", "签到")
            #expect(model.writing && model.prompt == nil)
            for _ in 0..<100 {
                if !model.busy { break }
                try await Task.sleep(for: .milliseconds(20))
            }
            let writes = await fixture.writes
            let reads = await fixture.indexReads
            #expect(writes == 1)
            #expect(reads == (outcome == "rejected" ? 0 : 1))
            #expect(!model.busy)
            switch outcome {
            case "success": #expect(model.feedback?.message == "签到成功")
            case "rejected": #expect(model.feedback?.message == "未到签到时间")
            default: #expect(model.feedback?.kind == .pending)
            }
        }
    }

    @Test func fastDesktopSkipsMobile() async {
        let cookie = CampusCookie(name: "wengine_vpn_ticketwebvpn_hunau_edu_cn", value: "test", domain: "webvpn.hunau.edu.cn")
        let session = CampusSession(account: "test", snapshot: CampusSessionSnapshot(account: "test", cookies: [cookie]))
        let fixture = ScoreRecoveryTransport(failures: 0)
        let client = ServiceClient(session: session, coordinator: CampusSessionCoordinator(), transport: fixture)
        let model = ScoreModel()
        await model.load(client, exam: false)
        #expect(model.grades.first?.usual == "98")
        let requests = await fixture.requests
        #expect(requests == ["cjcx_list"])
    }

    @Test func mobileGradesStayVisibleUntilDesktopRecovers() async {
        let cookies = [
            CampusCookie(name: "_uid", value: "123", domain: "chaoxing.com"),
            CampusCookie(name: "wengine_vpn_ticketwebvpn_hunau_edu_cn", value: "test", domain: "webvpn.hunau.edu.cn")
        ]
        let session = CampusSession(account: "test", snapshot: CampusSessionSnapshot(account: "test", cookies: cookies))
        let fixture = ScoreRecoveryTransport()
        let client = ServiceClient(session: session, coordinator: CampusSessionCoordinator(), transport: fixture)
        let model = ScoreModel()
        await model.load(client, exam: false)
        #expect(model.grades.first?.score == "90")
        #expect(model.waiting)
        await model.retryDesktop(client) { true }
        #expect(model.transcript?.grades.first?.usual == "98")
        #expect(!model.waiting)
        #expect(model.error == nil)
        let desktopReads = await fixture.desktopReads
        #expect(desktopReads == 5)
        let mobileReads = await fixture.mobileReads
        #expect(mobileReads == 1)
    }

    @Test func writeTimeoutDoesNotQualifyForRetry() {
        let timeout = CampusError.serviceHTTP(status: 504)
        #expect(timeout.requestFailure() == .transient)
        #expect(timeout.requestFailure(write: true) == .unconfirmed)
    }

    @Test func dockSelectionAndLegacyTitles() {
        #expect(CampusDestination.dock(nil) == [.card, .timetable])
        #expect(CampusDestination.dock("").isEmpty)
        #expect(CampusDestination.dock("unknown,card,门禁码,profile,score,survey,bus") == [.card, .score, .survey])
        #expect(CampusDestination.dock("考试安排,学习通通知,图书馆预约,课表,课程作业,门禁码") == [.notices, .timetable, .homework])
    }

    @Test func courseTimeAndParity() throws {
        let monday = try #require(CampusClock.date("2026-9-7"))
        let lesson = Lesson(name: "信号与系统", room: "十三教108", teacher: "李老师", type: 1)
        let sunday = Lesson(name: "双", day: 7, type: 2)
        let term = CoursePlan(name: "秋", start: monday, weeks: 20, lessons: [lesson, lesson, sunday])
        let slots = [1: SchoolPeriod(node: 1, startTime: "08:00", endTime: "08:45"),
                     2: SchoolPeriod(node: 2, startTime: "08:55", endTime: "09:40")]
        #expect(term.week(CampusClock.days(-1, from: monday)) == 0)
        #expect(term.occurrences(21).isEmpty)
        #expect(term.occurrences(1).count == 1)
        #expect(term.occurrences(2).first?.date == CampusClock.days(13, from: monday))
        let row = try #require(term.occurrences(1, times: slots).first)
        let iso = ISO8601DateFormatter()
        #expect(row.start?.addingTimeInterval(-1200) == iso.date(from: "2026-09-06T23:40:00Z"))
        #expect(row.end == iso.date(from: "2026-09-07T01:40:00Z"))
        #expect(term.occurrences(1, times: [1: slots[1]!]).first?.start == nil)
        #expect(term.occurrences(1, times: [1: slots[1]!, 2: slots[1]!]).first?.end == nil)
    }

    @Test func conflictsAndImportedWeeks() throws {
        let monday = try #require(CampusClock.date("2026-09-07"))
        let a = Lesson(name: "A")
        let b = Lesson(name: "实验", node: 2)
        let c = Lesson(name: "A", node: 4)
        let rows = [a, b, c, Lesson(name: "A", day: 2)]
        var plan = try CoursePlan.academic(start: monday, weeks: [rows, rows, [], [a]])
        #expect(plan.lessons.count == 5)
        #expect(plan.lessons.first?.last == 2)
        #expect(plan.occurrences(3).isEmpty)
        #expect(CoursePlan.blocks(plan.occurrences(2)).map(\.count) == [2, 1, 1])
        let palette = plan.palette()
        plan.lessons.reverse()
        #expect(plan.palette() == palette)
        #expect(palette["A"] != palette["实验"])
    }

    @Test func wakeUpValidation() throws {
        let file = """
        {}
        []
        {"tableName":"秋","maxWeek":20,"startDate":"2026-9-7"}
        [{"id":4,"courseName":"实验"}]
        [{"id":4,"day":7,"startNode":2,"step":2,"startWeek":1,"endWeek":10,"type":2}]
        """
        let plan = try CoursePlan.wakeUp("\u{feff}" + file)
        #expect(plan.occurrences(1).isEmpty)
        #expect(plan.occurrences(2).first?.lesson.name == "实验")
        #expect(throws: CampusError.invalidResponse) {
            try CoursePlan.wakeUp(file.replacingOccurrences(of: "2026-9-7", with: "2026-2-30"))
        }
        #expect(throws: CampusError.invalidResponse) { try CoursePlan.wakeUp("short") }
    }

    @Test func transcriptPreservesAttemptsAndOfficialSummary() throws {
        let html = """
        所修门数：2 所修总学分: 5 平均学分绩点：3.25 平均成绩：85
        <table id="dataList">
        <tr><th>开课学期</th><th>课程名称</th><th>成绩</th><th>绩点</th><th>备注</th><th>平时 成绩</th><th>期末成绩</th></tr>
        <tr><td>2025-1</td><td>A &amp; B</td><td><a>59</a></td><td>0</td><td>补考</td><td>89</td><td>0</td></tr>
        <tr><td>2025-2</td><td>A &amp; B</td><td>优秀</td><td>4</td><td></td></tr>
        </table>
        """
        let result = try Transcript.parse(html)
        #expect(result.grades.count == 2)
        #expect(result.summary["平均学分绩点"] == "3.25")
        let first = try #require(result.grades.first)
        #expect(first.name == "A & B")
        #expect(first.failed)
        #expect(first.points == "0")
        #expect(first.final == "0")
        #expect(first.usual == "89")
        #expect(first.fields["备注"] == "补考")
        #expect(Grade.credits(result.grades) == "暂无")
        #expect(Grade.credits(["2.50","1.5"].map { Grade(fields: ["学分": $0]) }) == "4")
        let model = ScoreModel()
        model.apply(result)
        #expect(model.selected == "2025-2")
        model.selected = ""
        model.apply(result)
        #expect(model.grades.count == 2)
        #expect(model.selected == "")
        #expect(model.latestTerm == "2025-2")
        #expect(ScoreModel().latestTerm.isEmpty)
        model.terms = [Semester(id: "2", name: "第二学期"), Semester(id: "1", name: "第一学期", current: true)]
        #expect(model.latestTerm == "2")
        let rows = [Grade(fields: ["课程名称":"数学", "学分":"2.5"])]
        let totals = ["所修门数":"8", "所修总学分":"16", "平均成绩":"80"]
        let metrics = CourseFilter(query: "数学").metrics(rows, selected: "", totals: totals)
        #expect(metrics.map { $0.1 } == ["1", "2.5"])
        #expect(CourseFilter().metrics(rows, selected: "2", totals: totals).count == 2)
        #expect(CourseFilter().metrics(rows, selected: "", totals: totals).last?.1 == "80")
        #expect(throws: CampusError.sessionExpired) { try Transcript.parse("<form>登录</form>") }
    }

    @Test func levelExamBoundaries() throws {
        let header = """
        <table id="dataList"><tr><th>序号</th><th>考级课程(等级)</th>
        <th>分数类成绩</th><th>等级类成绩</th><th>考级时间</th></tr>
        <tr><th>笔试</th><th>机试</th><th>总成绩</th><th>笔试</th><th>机试</th><th>总成绩</th></tr>
        """
        func row(_ name: String, _ score: String, _ date: String = "") -> String {
            "<tr><td>1</td><td>\(name)（\(name)）</td><td>0</td><td>0</td><td>\(score)</td><td></td><td></td><td>良好</td><td>\(date)</td></tr>"
        }
        let html = header + row("大学英语六级","424","2025-06-01") + row("大学英语六级","425","2025-12-01")
            + row("大学英语四级","425.0") + row("大学英语四级","424.9") + row("计算机四级","83") + row("CET-6","缺考") + "</table>"
        let exams = try Transcript.exams(html)
        #expect(exams.map(\.passed) == [true, false, true, false, nil, nil])
        #expect(exams.first?.name == "大学英语六级")
        #expect(exams.first?.details["总分"] == "425")
        #expect(throws: CampusError.invalidResponse) { try Transcript.exams(header + "<tr><td>1</td></tr></table>") }
    }

    @Test func deadlinesAndSubmissionStates() throws {
        let html = """
        <li onclick="goTask()" data="https://a.chaoxing.com/?taskrefId=1&amp;courseId=2&amp;clazzId=3">
        <div class="spanImg"><img src=""></div><div role="option"><p>实验报告</p>
        <span class="status">未提交</span><span>《化学》</span><span>限时1小时，剩余2天3小时5分钟</span></div></li>
        """
        let now = Date(timeIntervalSince1970: 0)
        let rows = try Homework.parse(html + html, now: now)
        #expect(rows.count == 1)
        let row = try #require(rows.first)
        #expect(row.due == now.addingTimeInterval(51 * 3600 + 300))
        #expect(row.url?.absoluteString.hasSuffix("phone/task-work?taskrefId=1&courseId=2&classId=3&ut=s") == true)
        #expect(row.window(now) == nil)
        let due = try #require(row.due)
        #expect(row.window(due.addingTimeInterval(-48 * 3600)) == 48)
        #expect(row.window(due.addingTimeInterval(-24 * 3600)) == 24)
        #expect(row.status(due) == .closed)
        var copy = row
        copy.due = due.addingTimeInterval(59)
        #expect(copy.stabilize(row).due == due)
        let done = try Homework.parse(html.replacingOccurrences(of: "未提交", with: "已提交"), now: now)
        #expect(done.first?.state == .done)
        #expect(Homework.taskURL("https://example.com/") == nil)
        #expect(throws: CampusError.sessionExpired) { try Homework.parse("<form>登录</form>", now: now) }
    }

    @Test func noticeTargetsAndFormatting() throws {
        let row = try Notice.parse(["uuid":"n","title":"放假问卷","sender":"学工系统",
            "content":"**重点** [作业](https://example.org/view)",
            "attachment":[["attCloudDisk":["fileName":"作业说明.pdf","objectId":"example"]]]])
        #expect(row.survey)
        #expect(row.resources.count == 2)
        #expect(row.resources.contains { $0.file && $0.suffix == "pdf" })
        #expect(row.resources.contains { $0.homework })
        #expect(String(row.formatted.characters) == "重点 作业")
    }

    @Test func noticePaginationAndHTML() throws {
        let a = try Notice.parse(["uuid":"a","idCode":"11","title":"标题","content":"摘要"])
        let b = try Notice.parse(["uuid":"b","idCode":"12"])
        var feed = NoticeFeed()
        feed.apply(NoticePage(rows: [a], next: "next"), more: false)
        feed.apply(NoticePage(rows: [a,b], next: "next"), more: true)
        #expect(feed.cursor.isEmpty)
        #expect(feed.rows.map(\.id) == ["a","b"])
        let detail = try Notice.parse(["content":"<script>hidden</script><ol start='3'><li>正文</li></ol><a href='/doc'>链接</a><img src='https://example.com/img.png'>"], fallback: a)
        #expect(detail.body.contains("3. 正文"))
        #expect(!detail.body.contains("hidden"))
        #expect(detail.resources.count == 2)
        #expect(detail.code == "11")
        feed.mark(detail.id)
        #expect(feed.rows.map(\.read) == [true,false])
    }
}

private actor CardTransport: CampusHTTPTransport {
    static let png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private(set) var requests = [URLRequest]()

    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url else { throw CampusError.invalidURL }
        requests.append(request)
        let html: String
        var headers = [String: String]()
        switch requests.count {
        case 1: html = "<html>旧主页</html>"
        case 2:
            headers["Location"] = "https://fin-serv.hunau.edu.cn/home/openHomePage?openid=new"
            html = ""
        case 3: html = "<a href='/card/openVirtualcard?x=1&amp;y=2'>门禁码</a>"
        case 4:
            html = "<img id='qrcode' src=' DATA:IMAGE/PNG;BASE64,\n\(Self.png.dropLast()) '>"
        default: throw CampusError.invalidResponse
        }
        guard let response = HTTPURLResponse(url: url, statusCode: headers.isEmpty ? 200 : 302,
                                             httpVersion: nil, headerFields: headers) else { throw CampusError.invalidResponse }
        return (Data(html.utf8), response)
    }
}

private actor SeatSignTransport: CampusHTTPTransport {
    private let outcome: String
    private(set) var writes = 0
    private(set) var indexReads = 0
    init(_ outcome: String) { self.outcome = outcome }

    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url,
              let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
        else { throw CampusError.invalidURL }
        var body = #"{"success":true,"data":{}}"#
        if url.lastPathComponent == "sign" {
            writes += 1
            if outcome == "timeout" { throw URLError(.timedOut) }
            if outcome == "rejected" { body = #"{"success":false,"msg":"未到签到时间"}"# }
        } else if url.path == "/data/apps/seat/index" {
            indexReads += 1
            body = #"{"success":true,"data":{"curReserves":[{"id":"1","status":"1"}]}}"#
        }
        return (Data(body.utf8), response)
    }
}

private actor ScoreRecoveryTransport: CampusHTTPTransport {
    private let failures: Int
    private var holdDesktop: Bool
    private(set) var requests = [String]()
    init(failures: Int = 4, holdDesktop: Bool = false) {
        self.failures = failures
        self.holdDesktop = holdDesktop
    }
    func releaseDesktop() { holdDesktop = false }
    private(set) var desktopReads = 0
    private(set) var mobileReads = 0

    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url else { throw CampusError.invalidURL }
        var status = 200
        var headers = [String:String]()
        var body = ""
        requests.append(url.lastPathComponent)
        switch url.lastPathComponent {
        case "cjcx_list":
            desktopReads += 1
            while holdDesktop { try await Task.sleep(for: .milliseconds(20)) }
            if desktopReads <= failures { throw CampusError.invalidResponse }
            body = """
            <table id="dataList"><tr><th>开课学期</th><th>课程名称</th><th>成绩</th><th>平时成绩</th></tr>
            <tr><td>2</td><td>数学</td><td>90</td><td>98</td></tr></table>
            """
        case "authorize":
            status = 302
            headers["Location"] = "https://ydjwxt.hunau.edu.cn/?token=test"
        case "semesterList":
            body = #"{"code":1,"data":[{"semesterId":"2"}]}"#
        case "termGPA":
            mobileReads += 1
            body = #"{"code":1,"data":[{"achievement":[{"courseName":"数学","fraction":"90"}]}]}"#
        default: throw CampusError.invalidURL
        }
        guard let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: headers)
        else { throw CampusError.invalidResponse }
        return (Data(body.utf8), response)
    }
}
