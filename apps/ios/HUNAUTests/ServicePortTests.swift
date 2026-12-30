import Foundation
import Testing
@testable import HUNAU

@MainActor
struct ServicePortTests {
    @Test func releaseDiagnosticsRequireProductionMetadata() {
        let info: [String: Any] = [
            "CFBundleShortVersionString": "1.2.3",
            "CFBundleVersion": "42",
            "BGTaskSchedulerPermittedIdentifiers": [StudyCenter.refreshID],
            "UIBackgroundModes": ["fetch"],
            "NSAppTransportSecurity": ["NSAllowsArbitraryLoads": false]
        ]
        let diagnostics = CampusReleaseDiagnostics.run(info: info)
        let allPassed = diagnostics.allSatisfy(\.passed)
        #expect(allPassed)
        #expect(CampusPermission.allCases.count == 3)
    }

    @Test func releaseDiagnosticsRejectMissingMetadata() {
        let diagnostics = CampusReleaseDiagnostics.run(info: [:])
        #expect(diagnostics.contains { !$0.passed })
    }

    @Test func leaveDynamicFieldsAndEditEncoding() throws {
        let spec = try LeaveSpec.parse("""
        <form><textarea name="qjsy"></textarea><input type="hidden" name="token" value="x">
        <select required name="qjlb"></select><label for="p">*附加</label>
        <input id="p" name="extra" value="例子"><input type="file" name="pathFile" accept=".pdf"></form>
        """)
        #expect(spec.hidden == ["token":"x"])
        #expect(spec.extras.count == 1)
        #expect(spec.extras.first?.required == true)
        #expect(spec.accept == ".pdf")
        let record = LeaveRecord(fields:["ID":"42","SHZT":"0","LXMC":"事假","LXR":"联系人","LXRDH":"13800000000",
                                         "KSSJ":"2026-12-01 09:00:00","JSSJ":"2026-12-01 10:00:00","QJSY":"原事由"])
        var draft = LeaveDraft(types:[LeaveChoice(id:"QJLX02",label:"事假")],regions:[],spec:spec,original:record)
        #expect(!draft.valid)
        draft.length = LeaveDuration(days:0,hours:1)
        let fields = try draft.fields()
        #expect(fields["operationType"] == "Update")
        #expect(fields["qjlxM.dm"] == "QJLX02")
        #expect(fields["jsHour"] == "1")
        #expect(fields["extra"] == "例子")
        let body = try draft.body()
        #expect(body.type == "application/x-www-form-urlencoded")
        let text = String(decoding:body.data,as:UTF8.self)
        #expect(text.contains("pathFile="))
        #expect(!text.contains("pathFile_upload_file_hid_input"))
        draft.file = ServiceFile(name:"proof.pdf",mime:"application/pdf",data:Data([1]))
        let multi = try draft.body()
        #expect(multi.type.hasPrefix("multipart/form-data;"))
        #expect(String(decoding:multi.data,as:UTF8.self).contains("1_1"))
    }

    @Test func iosReleaseSkipsAndroidOnlyPages() async throws {
        let release = try await IOSReleases.latest { page in
            let rows = page == 1 ? """
            [{"tag_name":"v2","draft":false,"prerelease":false,"assets":[{"name":"a.apk","state":"uploaded","size":10}]}]
            """ : """
            [
              {"tag_name":"v1.10","body":"iOS notes","draft":false,"prerelease":false,"assets":[
                {"name":"a.apk","state":"uploaded","size":10},{"name":"a #%.IPA","state":"uploaded","size":10}]},
              {"tag_name":"v1.9","draft":false,"prerelease":false,"assets":[{"name":"b.ipa","state":"uploaded","size":10}]}
            ]
            """
            return (Data(rows.utf8), page == 1)
        }
        #expect(release?.tag == "v1.10")
        #expect(release?.notes == "iOS notes")
        #expect(release?.url.absoluteString == "https://pub-fa8bbfa567f84511852b04303cdd9540.r2.dev/HUNAU_releases/a%20%23%25.IPA")
    }

    @Test func iosReleaseRequiresStableTagAndUploadedIPA() async throws {
        let release = try await IOSReleases.latest { _ in
            let rows = """
            [
              {"tag_name":"v4","draft":true,"prerelease":false,"assets":[{"name":"a.ipa","state":"uploaded","size":10}]},
              {"tag_name":"v3","draft":false,"prerelease":true,"assets":[{"name":"a.ipa","state":"uploaded","size":10}]},
              {"tag_name":"v2-beta","draft":false,"prerelease":false,"assets":[{"name":"a.ipa","state":"uploaded","size":10}]},
              {"tag_name":"v1","draft":false,"prerelease":false,"assets":[
                {"name":"a.ipa","state":"starter","size":10},{"name":"b.ipa","state":"uploaded","size":0},
                {"name":"../c.ipa","state":"uploaded","size":10}]}
            ]
            """
            return (Data(rows.utf8), false)
        }
        #expect(release == nil)
    }

    @Test func leaveRegionAndMobile() throws {
        let city = LeaveChoice(id:"c",label:"市")
        let region = LeaveChoice(id:"p",label:"省",children:[city])
        var draft = LeaveDraft(types:[LeaveChoice(id:"1",label:"病假")],regions:[region],spec:LeaveSpec())
        draft.type = "1"
        draft.start = "2026-10-01 08:00"
        draft.end = "2026-10-01 10:00"
        draft.reason = "就医"
        draft.length = LeaveDuration(days:0,hours:2)
        draft.contact = "联系人"
        draft.phone = " 13800000000 "
        draft.leaving = true
        draft.destination = "医院"
        draft.area = [region]
        #expect(!draft.valid)
        draft.area = [region,city]
        let fields = try draft.fields()
        #expect(fields["operationType"] == "Create")
        #expect(fields["lxqx.dm"] == "c")
        #expect(fields["lxrdh"] == "13800000000")
        draft.phone = "12800000000"
        #expect(!draft.valid)
    }

    @Test func leaveApprovalAndIdentity() throws {
        let record = LeaveRecord(fields:["ID":"a&b=2","SHZT":"9","SHJGMC":"已通过"])
        #expect(record.report?.parameter("dm") == "a&b=2")
        let changed = try LeaveRecord.parse(["shzt":["dm":"8","mc":"审核中"]],original:record)
        #expect(changed.report == nil)
        #expect(!changed.canCancel)
        let returned = try LeaveRecord.parse(["shjg":["mc":"退回"]],original:record)
        #expect(returned.canEdit)
        #expect(!returned.canCancel)
        #expect(throws: CampusError.invalidResponse) { try LeaveRecord.parse(["id":"other"],original:record) }
    }

    @Test func waterDeviceAndForm() throws {
        #expect(WaterAction.preferred(["001234","000123"],last:"000123") == "000123")
        #expect(WaterAction.preferred(["001234"],last:"999999") == "001234")
        #expect(WaterAction.preferred([],last:"000123") == "000123")
        #expect(!WaterAction.valid("１２３４５６"))
        let query = try WaterAction.devices.form("x+y","")
        let command = try WaterAction.start.form("sample","000123")
        #expect(query == "openid=x%2By")
        #expect(command == "openid=sample&poscode=000123")
        #expect(throws: ServiceMessage.self) { try WaterAction.end.form("sample","123") }
    }

    @Test func donghuSixthBuildingSeparatesCampusFloorAndRoomChoices() {
        let area = "东湖公寓（照明）", building = "东湖6栋"
        let catalog = ["测试2", "长安基地", "丹桂学生公寓", "东湖公寓（空调）", area, "丰泽公寓"]
        let buildings = ["东湖5栋", building]
        var rooms = (1...7).map { Meter(area: area, building: building, id: "m\($0)", name: "\($0)01", type: "yk") }
        rooms.append(Meter(area: area, building: "东湖5栋", id: "other", name: "801", type: "yk"))
        func choices(_ a: String, _ b: String, _ floor: Int?) -> [MeterPicker.Choice] {
            MeterPicker(area: a, building: b, floor: floor).choices(catalog: catalog, buildings: buildings, rooms: rooms)
        }
        let campuses = choices("", "", nil)
        #expect(campuses.contains(.campus(area)))
        #expect(choices(area, "", nil) == [.building("东湖5栋"), .building(building)])
        let floors = choices(area, building, nil)
        #expect(floors.map(\.title) == ["1楼","2楼","3楼","4楼","5楼","6楼","7楼"])
        #expect(Set(floors).isDisjoint(with: campuses))
        #expect(choices(area, building, 6) == [.room(rooms[5])])
        #expect(choices(area, building, nil) == floors)
        #expect(Meter.sameVariant("东湖公寓（照明）", "东湖公寓（照明）"))
        #expect(!Meter.sameVariant("东湖公寓（照明）", "东湖公寓（空调）"))
        #expect(Meter.sameVariant("东湖公寓", "东湖公寓（照明）"))
    }

    @Test func floorUsesRoomNumberAndKeepsOtherSeparate() {
        let rooms = ["东湖6栋-302-1", "A３０１室", "1001", "值班室"].map {
            Meter(area: "东湖公寓", building: "东湖6栋", id: $0, name: $0, type: "yk")
        }.sorted(by: Meter.roomOrder)
        #expect(rooms.map(\.name) == ["A３０１室", "东湖6栋-302-1", "1001", "值班室"])
        #expect(rooms.map(\.floor) == [3, 3, 10, MeterPicker.other])
        #expect(MeterPicker.Choice.floor(10).title == "10楼")
        #expect(MeterPicker.Choice.floor(MeterPicker.other).title == "其他宿舍")
    }

    @Test func meterMappingAndCampusEnvelope() throws {
        let room = Meter(area:"丰泽公寓（照明）",building:"丰3栋A",id:"001",name:"101",type:"rt")
        #expect(room.destination("丰泽公寓空调") == "丰泽3A栋")
        #expect(Meter.restore(room.stored) == room)
        let sample = "xKtsJFyY99vjKhmwbXB6oVZ0mKb/yrgtXqcvtQGJbv3Zd/z6LSRhj0CPEIjoze7X4D6uAl66kcp7s8mU"
        let content = try Dkyw.decrypt(sample)
        #expect(String(decoding:content,as:UTF8.self).contains("余额不足"))
        let data = Data(room.label.utf8)
        let result = try Dkyw.decrypt(Dkyw.encrypt(data))
        #expect(result == data)
    }

    @Test func paymentFormAndAllowedDestinations() throws {
        let html = #"<form action="https://openapi.alipay.com/gateway.do"><input name="sign" value="a+b&amp;c"></form>"#
        let order = try Checkout.parse(["htmlpost":html],method:.alipay)
        #expect(order.body == "sign=a%2Bb%26c")
        #expect(throws: CampusError.disallowedRedirect) {
            try Checkout.parse(["htmlpost":html.replacingOccurrences(of:"alipay.com",with:"alipay.com.example.org")],method:.alipay)
        }
        #expect(!PayMethod.wechat.allowed(URL(string:"https://wx.tenpay.com.example.org/")!))
        #expect(PayMethod.amount("10") == 10)
        for text in ["0","-1","+2","1.5"," 12","2147483648"] { #expect(PayMethod.amount(text) == nil) }
    }

    @Test func incompleteSurveyReadIsRetried() async throws {
        actor Replies {
            var count = 0
            func load() throws -> String {
                count += 1
                let raw = count == 1 ? "{" : #"{"aaData":[]}"#
                let object = try raw.object()
                guard object["aaData"] != nil else { throw CampusError.invalidResponse }
                return "ok"
            }
        }
        let replies = Replies()
        let result = try await readSurvey { try await replies.load() }
        #expect(result == "ok")
        #expect(await replies.count == 2)
    }

    @Test func electricityRequiresSerialInput() throws {
        let html = "<p class='bdb'>示例：123</p>"
        let card = try RechargeCard.parse(html, home: "")
        #expect(card.serial == "123")
        do {
            _ = try RechargeCard.parse(html, home: "", requireSerialInput: true)
            Issue.record("缺少校园卡号时应停止充值")
        } catch let error as ServiceMessage {
            #expect(error.message == "无法读取校园卡，请检查当前是否处于可充值时段")
        }
    }

    @Test func timedOutTradesAreNotReplayed() async throws {
        let transport = TimeoutTransport()
        let client = ServiceClient(session: CampusSession(account: "demo"), coordinator: CampusSessionCoordinator(), transport: transport)
        let url = try #require(URL(string: CardService.base))
        let response = try #require(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
        let api = CardService(client: client, entry: CampusPage(url: url, data: Data(), response: response), openID: "demo")
        let card = RechargeCard(name: "示例", serial: "123", balance: "0")
        for method in [PayMethod.wechat, .alipay] {
            do {
                _ = try await api.create(card, yuan: 10, method: method)
                Issue.record("模拟下单应超时")
            } catch CampusError.network {}
        }
        let room = Meter(area: "园区", building: "楼栋", id: "1", name: "101", type: "yk")
        do {
            try await api.payElectricity(room, serial: card.serial, yuan: 10)
            Issue.record("模拟电费交易应超时")
        } catch let error as ServiceMessage {
            #expect(error.message.contains("待核实"))
        }
        let paths = await transport.paths
        let bind = "/myaccount/userlastbind"
        #expect(paths == [bind, "/wxpay/transferFromWx2Card", bind, "/alipay/transferFromAlipay2Card",
                          bind, "/elepay/createPreThirdTrade"])
    }

    @Test func paymentRequiresEvidence() throws {
        let card = try RechargeCard.parse("<input name=idserial value=123><p>余额：<span>0.00</span></p>",home:"余额：20.00")
        #expect(card.balance == "0.00")
        #expect(card.credited(RechargeCard(name:"",serial:"123",balance:"10.00"),yuan:10))
        #expect(!card.credited(RechargeCard(name:"",serial:"999",balance:"10.00"),yuan:10))
        #expect(!card.credited(RechargeCard(name:"",serial:"123",balance:"10.01"),yuan:10))
        let statuses = try ["<script>支付成功</script>","<p id=message>已取消</p>","充值成功"].map {
            try PaymentStatus.parse("/",html:$0)
        }
        #expect(statuses == [.pending,.failed,.success])
    }

    @Test func transactionsUseInclusiveDaysAndCategoryPriority() throws {
        let begin = try #require(SchoolDate.parse("2026-11-30"))
        let rows = Trade.parse([["mername":"芷兰3栋食堂","txamt":"-0.10"],["mername":"丰3栋A","txamt":"-0.20"],
                                ["mername":"微信支付转账充值","txamt":"25","type":"4"],["mername":"食堂","txamt":"-50","type":"4"]])
        let stats = TradeStats(rows,begin:begin,end:CampusClock.days(1,from:begin))
        #expect(stats.sum("1") == Decimal(string:"0.30"))
        #expect(stats.sum("2") == 25)
        #expect(stats.daily == Decimal(string:"0.15"))
        #expect(stats.winner == "water")
        #expect(stats.records("4").count == 1)
    }

    @Test func repairDateAndAvailability() throws {
        let sunday = try #require(SchoolDate.parse("2026-12-13"))
        #expect(sunday.milliseconds == 1797091200000)
        #expect(sunday.repairWeekend)
        #expect(Date.repairWeek(sunday).count == 6)
        #expect(SchoolDate.parse("1970/01/01 08:00")?.milliseconds == 0)
        #expect(SchoolDate.parse("2026-02-30") == nil)
        #expect(SchoolDate.parse(String(Int64.max)) == nil)
        let slots = [RepairChoice(id:"9_10",label:"晚"),RepairChoice(id:"8_9",label:"早")]
        let schedule = RepairSchedule("",options:slots,excluded:["8_9"])
        #expect(schedule.accepts("9_10"))
        #expect(!schedule.accepts("8_9"))
        #expect(RepairSchedule("",options:slots,excluded:["8_9","9_10"]).soldOut)
        #expect(!RepairSchedule("",options:[],excluded:[]).soldOut)
        #expect(RepairField.matches("东湖区",id:"a",links:[],path:"东湖一栋"))
        #expect(!RepairField.matches("东湖区",id:"a",links:["b"],path:"东湖一栋"))
    }

    @Test func repairDynamicPayloadAndAction() throws {
        let fields: [CampusJSON] = [["name":"group","editor":"group"],["name":"wtmsh","validate":["required":true]],
                                    ["name":"scwttp","editor":"upload"],["name":"yyrq"],["name":"location","editor":"reference"]]
        let config: CampusJSON = ["components":fields,"rules":[["rule_id":"rule"]]]
        let form = RepairForm(catalog:RepairCatalog.all[0],initial:["id":"draft","wtmsh":"原有内容","apply_user":"uid"],
                              node:"start",type:"type",construct:config,actions:[["id":"save","name":"保存草稿"],["id":"send","display_name":"提交"]])
        #expect(form.fields.first?.id == "yyrq")
        #expect(form.fields.count == 4)
        var edited = form
        edited.values["location"] = ["id":"room"]
        edited.values["yyrq"] = "1970-01-01 08:00"
        let payload = try edited.params(saving:true)
        #expect(payload[0] as? String == "save")
        let args = try #require(payload[1] as? [CampusJSON])
        #expect(args[1]["location"] as? String == "room")
        #expect(args[1]["scwttp"] as? Int == 0)
        #expect(args[1]["yyrq"] as? Int64 == 0)
        let change = try edited.dateParams(Date(timeIntervalSince1970:0))
        let data = try #require((change[2] as? CampusJSON)?["data"] as? CampusJSON)
        #expect(data["yywxsj"] is NSNull)
        let order = RepairOrder(raw:["id":"o","type":["id":"t"],"service_catalog":["id":RepairCatalog.all[3].id],"flow_status":"CLOSED"])
        #expect(order.catalog?.title == "业务系统报修")
        #expect(order.status == "已完成")
        let action = order.params(["id":"cancel","possessor":"node"],name:"",account:"demo")
        let parts = try #require(action[1] as? [CampusJSON])
        #expect(parts[0].field("node") == "node")
    }

    @Test func repairProtocolFixtures() throws {
        #expect(RepairAPI.stamp(Data(#"{"a":1}"#.utf8),16) == "3fd443721b0a5747f3fae4dc20dc448e10")
        #expect(Set(RepairFolder.allCases.map(\.method)).count == 3)
        let decoded = try RepairAPI.decode(Data(#"{"result":"ok"}"#.utf8).base64EncodedString())
        #expect(decoded.field("result") == "ok")
        #expect(throws: CampusError.sessionExpired) { try RepairAPI.decode(#"{"error":{"code":401}}"#) }
    }

    @Test func repairEnvelopeMatchesAndroid() throws {
        let login = try RepairAPI.rpcBody("/v2/login/isAuthenticated", nil, date: false)
        #expect(String(decoding: login, as: UTF8.self) == #"{"jsonrpc":"2.0","method":"/v2/login/isAuthenticated","id":"1","params":null}"#)
        let body = try RepairAPI.rpcBody("/v2/workorder/data/getById", ["类型", "a/b\"c"], date: false)
        #expect(String(decoding: body, as: UTF8.self) == #"{"jsonrpc":"2.0","method":"/v2/workorder/data/getById","id":"1","params":["类型","a/b\"c"]}"#)
        let validation = try RepairAPI.rpcBody("/v2/workorder/formRule/execute", [], date: true)
        #expect(String(decoding: validation, as: UTF8.self).hasSuffix(#""id":1,"params":[]}"#))
    }

    @Test func repairHandlesWrappedAndMultilineResponses() throws {
        let json = #"{"result":"ok"}"#
        let encoded = Data(json.utf8).base64EncodedString().replacingOccurrences(of: "=", with: "")
        let wrapped = "\"\(encoded)\""
        let multiline = String(encoded.prefix(6)) + "\r\n" + String(encoded.dropFirst(6))
        for value in ["\u{FEFF}" + json, multiline, wrapped] {
            let response = try RepairAPI.decode(value)
            #expect(response.field("result") == "ok")
        }
        let direct = try RepairAPI.decode(#"{"data":[{"id":"o"}]}"#)
        let array = try RepairAPI.decode(#"[{"id":"o"}]"#)
        #expect(direct["result"] is CampusJSON)
        #expect(array["result"] is [Any])
        #expect(throws: RepairParseError.self) { try RepairAPI.decode("{") }
        #expect(throws: ServiceMessage.self) { try RepairAPI.decode(#"{"error":{"message":"无权限"}}"#) }
    }

    @Test func repairListAndDetailRetryOnlyTheFailedRead() async throws {
        let transport = RepairFixtureTransport()
        let client = ServiceClient(session: CampusSession(account: "demo"), coordinator: CampusSessionCoordinator(), transport: transport)
        let api = RepairAPI(client: client, uid: "u")
        let list = try await api.orders(.active, page: 1)
        let first = try #require(list.first)
        let detail = try await api.detail(first)
        #expect(detail.order.description == "灯不亮")
        #expect(!detail.incomplete)
        let requests = await transport.requests
        let methods = requests.compactMap { $0.url?.parameter("p") }
        #expect(methods.filter { $0 == RepairFolder.active.method }.count == 2)
        #expect(methods.filter { $0 == "/v2/workorder/data/getById" }.count == 2)
        #expect(methods.filter { $0 == "/v2/file/list" }.count == 1)
        for request in requests {
            let body = try #require(request.httpBody)
            let time = try #require(Int64(request.url?.parameter("t") ?? ""))
            #expect(request.value(forHTTPHeaderField: "X-SR-A") == RepairAPI.stamp(body, time))
            #expect(request.value(forHTTPHeaderField: "Content-Type") == "application/json")
        }
    }

    @Test func repairParseRetriesAreBoundedAndNeverRepeatWrites() async throws {
        let transport = RepairFixtureTransport()
        let client = ServiceClient(session: CampusSession(account: "demo"), coordinator: CampusSessionCoordinator(), transport: transport)
        let api = RepairAPI(client: client, uid: "u")
        do { _ = try await api.orders(.draft, page: 1); Issue.record("持续解析错误应停止重试") }
        catch RepairParseError.request {}
        do { try await api.execute(["action"]); Issue.record("工单操作不应重发") }
        catch RepairParseError.request {}
        let requests = await transport.requests
        let methods = requests.compactMap { $0.url?.parameter("p") }
        #expect(methods == [RepairFolder.draft.method, RepairFolder.draft.method, "/v2/workorder/action/executeWithValidate"])
    }

    @Test func versions() throws {
        let results = try [("v1.0.0","1.0"),("v1.10","1.9"),("1","1.0.1")].map { try compareVersions($0.0,$0.1) }
        #expect(results == [.orderedSame,.orderedDescending,.orderedAscending])
        #expect(throws: ServiceMessage.self) { try compareVersions("preview","1.0") }
    }

    @Test func timedOutWritesAreNotReplayed() async throws {
        let transport = TimeoutTransport()
        let client = ServiceClient(session:CampusSession(account:"demo"),coordinator:CampusSessionCoordinator(),transport:transport)
        let row = LeaveRecord(fields:["ID":"42","SHZT":"0"])
        do { try await LeaveAPI(client:client).write(nil,cancel:row); Issue.record("撤销应超时") }
        catch CampusError.network {}
        do { try await RepairAPI(client:client).execute(["action"]); Issue.record("工单操作应超时") }
        catch CampusError.network {}
        do { _ = try await WaterAction.start.send(client,"sample","123456"); Issue.record("开阀应超时") }
        catch CampusError.network {}
        let paths = await transport.paths
        #expect(paths == ["/content/student/leave/apply_stu/del","/relax/mobile/rpc","/boiling/termcodeOpenValve"])
    }
}

private actor RepairFixtureTransport: CampusHTTPTransport {
    private(set) var requests = [URLRequest]()
    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url, let method = url.parameter("p"),
              let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil) else {
            throw CampusError.invalidURL
        }
        let first = !requests.contains { $0.url?.parameter("p") == method }
        requests.append(request)
        let error = #"{"error":{"code":-32700,"message":"Parse error"}}"#
        let raw: String
        switch method {
        case RepairFolder.active.method:
            raw = first ? error : #"{"result":{"data":[{"id":"o","type":"t"}]}}"#
        case "/v2/workorder/data/getById":
            raw = first ? #"{"error":{"message":"parse error"}}"# : #"{"result":{"id":"o","wtmsh":"灯不亮"}}"#
        case "/v2/workorder/orderConfig/getNodeByOrder": raw = #"{"result":"node"}"#
        case "/v2/workorder/view/form/getNotRelationOrderForm": raw = #"{"result":[{"constructData":{"components":[]}}]}"#
        case RepairFolder.draft.method, "/v2/workorder/action/executeWithValidate": raw = error
        default: raw = #"{"result":[]}"#
        }
        return (Data(raw.utf8), response)
    }
}

private actor TimeoutTransport: CampusHTTPTransport {
    private(set) var paths = [String]()
    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        paths.append(request.url?.path ?? "")
        if let url = request.url, url.path == "/myaccount/userlastbind",
           let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil) {
            return (Data(#"{"success":true}"#.utf8), response)
        }
        throw CampusError.network(reason:"模拟超时")
    }
}
