import Foundation
import CryptoKit
import OSLog

nonisolated enum RepairParseError: LocalizedError, Sendable {
    case request, response

    var errorDescription: String? {
        switch self {
        case .request: return "报修平台未能解析请求，请稍后刷新"
        case .response: return "报修平台返回的数据不完整，请稍后刷新"
        }
    }
}

nonisolated struct RepairDetail {
    let order: RepairOrder
    var actions = [CampusJSON]()
    var logs = [CampusJSON]()
    var fields = [RepairField]()
    var files = [CampusJSON]()
    var incomplete = false
}

nonisolated struct RepairAPI: Sendable {
    private static let log = Logger(subsystem: "com.campusbox.HUNAU", category: "Repair")
    static let base = "https://bxpt.hunau.edu.cn"
    static let rpcPath = base + "/relax/mobile/rpc"
    static let logType = "737fb2a0-a9a5-41fd-b36f-d32d604e2128"
    static let relation = "42e2bb1d-2d74-4cc7-a53b-ba5413b14792"
    let client: ServiceClient
    var uid = ""
    var name = ""
    private var headers: [String:String] {
        ["Origin":Self.base,"Referer":Self.base + "/relax/mobile/index.html","X-Requested-With":"XMLHttpRequest","X-User-Lang":"zh-CN"]
    }
    static func stamp(_ body: Data, _ now: Int64) -> String {
        let hash = Insecure.MD5.hash(data: Data("jsonrpc: ".utf8) + body)
        return hash.map { String(format: "%02x", $0) }.joined() + String(now, radix: 16)
    }
    // Keep the mobile gateway's envelope in Android's wire order. Sign the
    // resulting UTF-8 bytes directly, without re-serializing the dictionary.
    static func rpcBody(_ method: String, _ params: [Any]?, date: Bool) throws -> Data {
        let methodJSON = try JSONSerialization.data(withJSONObject: method, options: [.fragmentsAllowed, .withoutEscapingSlashes])
        var data = Data(#"{"jsonrpc":"2.0","method":"#.utf8)
        data.append(methodJSON)
        data.append(contentsOf: (date ? #","id":1,"params":"# : #","id":"1","params":"#).utf8)
        if let params {
            guard JSONSerialization.isValidJSONObject(params) else { throw CampusError.invalidResponse }
            data.append(try JSONSerialization.data(withJSONObject: params, options: [.withoutEscapingSlashes, .sortedKeys]))
        } else {
            data.append(contentsOf: "null".utf8)
        }
        data.append(0x7d)
        return data
    }

    static func decode(_ raw: String) throws -> CampusJSON {
        let trim = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}"))
        var value = raw.trimmingCharacters(in: trim)
        if value.hasPrefix("\""), let unwrapped = try? JSONDecoder().decode(String.self, from: Data(value.utf8)) {
            value = unwrapped.trimmingCharacters(in: trim)
        }
        if value.hasPrefix("<") { throw CampusError.sessionExpired }
        if value.lowercased() == "parse error" { throw RepairParseError.request }
        if !value.hasPrefix("{") && !value.hasPrefix("[") {
            var encoded = value.filter { !$0.isWhitespace }
            let remainder = encoded.utf8.count % 4
            guard !encoded.isEmpty, remainder != 1 else { throw RepairParseError.response }
            if remainder != 0 { encoded += String(repeating: "=", count: 4 - remainder) }
            guard let data = Data(base64Encoded: encoded), let text = String(data: data, encoding: .utf8) else {
                throw RepairParseError.response
            }
            value = text.trimmingCharacters(in: trim)
            if value.hasPrefix("<") { throw CampusError.sessionExpired }
        }
        guard let parsed = try? JSONSerialization.jsonObject(with: Data(value.utf8), options: [.fragmentsAllowed]) else {
            throw RepairParseError.response
        }
        let object: CampusJSON
        if let envelope = parsed as? CampusJSON {
            // The gateway normally returns JSON-RPC, but some list/detail
            // responses are returned as the result object directly.
            object = envelope["result"] != nil || envelope["error"] != nil
                ? envelope
                : ["result": envelope]
        } else if let rows = parsed as? [Any] {
            object = ["result": rows]
        } else {
            throw RepairParseError.response
        }
        if let error = object["error"], !(error is NSNull) {
            let item = error as? CampusJSON
            let reason = item?.display("message","data") ?? repairText(error)
            if ["401","403"].contains(item?.field("code") ?? "") || !reason.captures("(?i)未登录|未授权|会话已|not login").isEmpty {
                throw CampusError.sessionExpired
            }
            if item?.field("code") == "-32700" || reason.lowercased().hasPrefix("parse error") {
                throw RepairParseError.request
            }
            throw ServiceMessage(String(reason.prefix(120)).or("报修平台拒绝了请求"))
        }
        return object
    }

    private func readRPC(_ method: String, _ params: [Any]? = nil, date: Bool = false) async throws -> Any {
        do { return try await rpc(method, params, date: date) }
        catch is RepairParseError {
            try await Task.sleep(for: .milliseconds(300))
            return try await rpc(method, params, date: date)
        }
    }

    // Writes, including action execution and attachment changes, are single-shot.
    private func rpc(_ method: String, _ params: [Any]? = nil, date: Bool = false) async throws -> Any {
        let data = try Self.rpcBody(method, params, date: date)
        let now = SchoolDate.millis
        var headers = self.headers
        headers["X-SR-A"] = Self.stamp(data, now)
        if date { headers["Referer"] = Self.base + "/relax/" }
        let path = date ? Self.base + "/relax/rpc?tm=\(now)" : Self.rpcPath + "?p=\(method.queryValue)&t=\(now)"
        guard let url = URL(string: path) else { throw CampusError.invalidURL }
        let page = try await client.request(url, hosts: ["bxpt.hunau.edu.cn"], headers: headers,
                                            body: ServiceBody(data: data,type:"application/json"), timeout: 25)
        do {
            let response = try Self.decode(page.text())
            guard let result = response["result"] else { throw RepairParseError.response }
            return result
        } catch let error as RepairParseError {
            // Only static method names, failure kind and byte counts. Never log ticket or form data.
            Self.log.error("RPC \(method, privacy: .public) parse failure \(String(describing: error), privacy: .public), request bytes \(data.count), response bytes \(page.data.count)")
            throw error
        }
    }

    private func authenticated(exchange: Bool) async throws -> Self {
        if exchange {
            await client.session.clearRepairCookies()
            let service = "http://bxpt.hunau.edu.cn/relax/sso/cas/login".queryValue
            let login = URL(string: "https://\(CampusEndpoint.ssoHost)/cas/login?service=" + service)!
            let page = try await CampusPageLoader(session: client.session, transport: client.transport).page(start: login)
            guard page.url.host == "bxpt.hunau.edu.cn" else { throw CampusError.sessionExpired }
        }
        guard let person = try await readRPC("/v2/login/isAuthenticated") as? CampusJSON, !person.field("id").isEmpty else {
            throw CampusError.sessionExpired
        }
        let holder = await client.session.holder
        let name = (holder.name ?? "").or(person.display("real_name","display_name","xm","realName","name"))
        return Self(client: client, uid: person.field("id"), name: name)
    }

    // Only the read closure may be repeated. A failed subsystem exchange
    // invalidates its cookies and requests one coordinated SSO renewal.
    func read<T>(_ operation: @escaping @Sendable (RepairAPI) async throws -> T) async throws -> T {
        try await campusRead {
            let generation = await client.session.generation
            var active: RepairAPI?
            if !uid.isEmpty { active = self }
            else {
                do { active = try await authenticated(exchange: false) }
                catch CampusError.sessionExpired { active = nil }
            }
            if let active {
                do { return try await operation(active) }
                catch CampusError.sessionExpired {}
            }
            let renewed: RepairAPI
            do { renewed = try await authenticated(exchange: true) }
            catch CampusError.sessionExpired {
                try Task.checkCancellation()
                let session = await client.coordinator.current
                guard session === client.session else { throw CampusError.sessionExpired }
                let current = await client.session.generation
                if current == generation { try await client.coordinator.reauthenticate() }
                renewed = try await authenticated(exchange: true)
            }
            return try await operation(renewed)
        }
    }

    func orders(_ folder: RepairFolder, page: Int) async throws -> [RepairOrder] {
        guard let result = try await readRPC(folder.method, folder.query(uid, page)) as? CampusJSON,
              let rows = result["data"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        return rows.map { RepairOrder(raw: $0) }
    }
    private func data(_ order: RepairOrder, fallback: String = "") async throws -> CampusJSON {
        guard let raw = try await readRPC("/v2/workorder/data/getById",[order.type.or(fallback),order.id]) as? CampusJSON,
              raw.field("id").or(order.id) == order.id else { throw CampusError.invalidResponse }
        return raw
    }
    private func construct(_ catalog: String, id: String, creator: String? = nil) async throws -> CampusJSON {
        var params: CampusJSON = ["create_user":NSNull(),"id":id,"service_catalog":catalog]
        if let creator { params["create_user"] = creator }
        let value = try await readRPC("/v2/workorder/view/form/getNotRelationOrderForm",[catalog,"apply",params])
        guard let raw = repairRows(value).first?["constructData"] else { throw CampusError.invalidResponse }
        if let obj = raw as? CampusJSON { return obj }
        return try repairText(raw).object()
    }
    func form(_ catalog: RepairCatalog, draft: RepairOrder?) async throws -> RepairForm {
        let id: String
        if let draft { id = draft.id }
        else { id = repairText(try await readRPC("/v2/cmdb/ci/id",[])) }
        guard let info = try await readRPC("/v2/workorder/serviceitem/card/getMobileCatalogById",[catalog.id]) as? CampusJSON else {
            throw CampusError.invalidResponse
        }
        let config = try await construct(catalog.id, id: id)
        let type = config.display("ciType").or(info.ref("type"))
        let node = repairText(try await readRPC("/v2/workorder/orderConfig/getNodeByServiceCatalog",[catalog.id]))
        guard !id.isEmpty && !node.isEmpty && !type.isEmpty else { throw CampusError.invalidResponse }
        let actions = repairRows(try await readRPC("/v2/workorder/action/list",[node,""]))
        var initial: CampusJSON = ["id":id,"type":type,"source":"mobile","priority_group":"2","apply_user":uid,"xm":name,"xgh":client.session.account]
        if let draft {
            initial.merge(draft.raw) { _, value in value }
            initial.merge(try await data(draft, fallback: type)) { _, value in value }
            initial["id"] = id
            if initial.display("wtmsh").isEmpty { initial["wtmsh"] = draft.description }
        }
        var result = RepairForm(catalog: catalog, initial: initial, node: node, type: type, construct: config, actions: actions)
        guard result.fields.contains(where: { !$0.hidden }) else { throw ServiceMessage("报修表单缺少可用字段") }
        if draft != nil {
            for field in result.fields where field.upload {
                let items = try await files(id, field.id)
                result.files[field.id] = items
                result.values[field.id] = items.count
            }
        }
        return result
    }

    func choices(_ field: RepairField, form: RepairForm, query: String = "") async throws -> [RepairChoice] {
        let m = field.meta
        let parentObject = form.values[field.parent] as? CampusJSON
        let parent = field.building || field.facility
            ? parentObject?.field("name","id","value") ?? form.values.display(field.parent) : form.values.ref(field.parent)
        let parentLabel = form.values.display(field.parent)
        let local = field.options
        if field.project {
            return RepairField.projects.map { title, code in
                let option = local.first { repairText($0) == title || $0.display("text","title") == title }
                return RepairChoice(id: field.id == "bxxm" ? code : option?.field("value","id","name").or(title) ?? title, label: title)
            }.filter { query.isEmpty || $0.label.localizedCaseInsensitiveContains(query) }
        }
        let reference = field.editor == "reference" && (!field.slot || m.ref("lookupType").isEmpty)
        var type = reference ? m.ref("referenceType").or(m.ref("reference")) : m.display("lookupType","reference","referenceType")
        if field.slot && !reference {
            type = ["lookupType","lookup_type","reference","referenceType"].map { m.ref($0) }.first { !$0.isEmpty } ?? ""
        }
        let byPark = field.parkBuilding && !parent.isEmpty && ["","quyu"].contains(m.field("parentAttribute"))
        var criteria = [CampusJSON]()
        if field.facility {
            let project = (form.values[field.projectKey] as? CampusJSON)?.field("name","id","value","display_name") ?? form.values.display(field.projectKey)
            guard !project.isEmpty && !parent.isEmpty else { return [] }
            let code = RepairField.projects.first { $0.0 == project }?.1 ?? project
            criteria = [condition("bxfl","eq",code),condition("qyxx","eq",parent)]
        } else if !field.slot && !parent.isEmpty && !byPark {
            criteria.append(condition(m.field("parentAttribute").or(field.building ? "quyu" : field.parent),"eq",parent))
        }
        var rows = [CampusJSON]()
        if !local.isEmpty && !field.facility {
            rows = local.filter { field.building || field.slot || parent.isEmpty || ["",parent].contains($0.display("parent","parentId")) }
        } else {
            guard !type.isEmpty else { throw ServiceMessage("平台未提供可选项") }
            if !reference {
                criteria.append(condition("lookup_type","eq",type))
                if !field.slot, let omit = m["notInNames"] as? [Any] { criteria.append(condition("name","notin",omit)) }
            }
            var filter: CampusJSON = ["query":query]
            if !criteria.isEmpty { filter["attribute"] = ["and":criteria] }
            var page = 1
            var seen = Set<String>()
            while true {
                let params: CampusJSON = ["pageSize":100,"pageIndex":page,"orders":repairSort(reference ? "display_name" : "index"),"filter":filter]
                let batch: [CampusJSON]
                if reference {
                    do { batch = repairRows(try await readRPC("/v2/cmdb/ci/page",[type,params])) }
                    catch is ServiceMessage { batch = repairRows(try await readRPC("/v2/cmdb/ci/list",[type,params])) }
                } else { batch = repairRows(try await readRPC("/v2/cmdb/meta/lookup/page",[params])) }
                let fresh = batch.filter { seen.insert($0.field("id","name","value") + repairText($0)).inserted }
                rows += fresh
                if !byPark || batch.count < 100 || fresh.isEmpty { break }
                page += 1
            }
        }
        var unique = Set<String>()
        return rows.compactMap { row in
            if field.building && !parent.isEmpty && (!local.isEmpty || byPark) {
                let keys = [m.field("parentAttribute"),field.parent,"quyu","yuanqu","szyq","ssyq","yq","area","region","campus","qy","ssqy","parentId","parent"]
                let links = keys.flatMap { key in [row.ref(key),row.display(key),(row[key] as? CampusJSON)?.field("name","value") ?? ""] }.filter { !$0.isEmpty }
                guard RepairField.matches(parentLabel,id:parent,links:links,path:row.display("name_path") + repairText(row)) else { return nil }
            }
            let id = field.id == "yywxsj" ? row.field("name","value","id") : (reference ? row.field("id","value") : row.field("value","name","id"))
            let label = repairText(row).or(row.field("text","title")).or(id)
            guard !id.isEmpty, query.isEmpty || label.localizedCaseInsensitiveContains(query), unique.insert(id).inserted else { return nil }
            return RepairChoice(id:id,label:label)
        }
    }

    func schedule(_ form: RepairForm, day: Date) async throws -> RepairSchedule {
        let result = try await readRPC("/v2/workorder/formRule/execute",form.dateParams(day),date:true) as? CampusJSON
        guard let validation = result?["validate"] as? CampusJSON, validation["form"] is [Any] else { throw CampusError.invalidResponse }
        let messages = repairRows(validation["form"]) + repairRows(validation["fields"])
        var seen = Set<String>()
        let text = messages.map { $0.display("message") }.filter { !$0.isEmpty && seen.insert($0).inserted }.joined(separator: "\n")
        let field = repairRows(result?["fields"]).first { $0.display("name") == "yywxsj" }
        let filter = field?["filter"] as? CampusJSON
        let nested = filter?["filter"] as? CampusJSON
        let attrs = nested?["attribute"] as? CampusJSON
        var excluded = Set<String>()
        for item in repairRows(attrs?["and"]) {
            if let simple = item["simple"] as? CampusJSON, simple.field("operator") == "notin", simple.field("name") == "name" {
                guard let codes = simple["value"] as? [String] else { throw CampusError.invalidResponse }
                excluded.formUnion(codes)
            }
        }
        if !text.isEmpty { return RepairSchedule(text, options: [], excluded: excluded) }
        guard let slot = form.fields.first(where: { $0.id == "yywxsj" && !$0.hidden }), filter != nil else { throw ServiceMessage("未获取到预约时段规则，请重新查询") }
        let dictionary = try await choices(slot, form: form)
        return RepairSchedule("", options: dictionary, excluded: excluded)
    }

    func execute(_ params: [Any]) async throws {
        guard let result = try await rpc("/v2/workorder/action/executeWithValidate",params) as? CampusJSON else { throw CampusError.invalidResponse }
        if result.flag("state") != true { throw ServiceMessage(result.display("error","message").or("操作未成功，请检查表单或工单状态")) }
    }
    private func files(_ id: String, _ key: String) async throws -> [CampusJSON] {
        let params: CampusJSON = ["filter":["attribute":condition("instance","eq",id + "-" + key)],"orders":repairSort("create_time")]
        return repairRows(try await readRPC("/v2/file/list",[params]))
    }
    func detail(_ item: RepairOrder) async throws -> RepairDetail {
        var raw = item.raw
        raw.merge(try await data(item)) { _, value in value }
        var detail = RepairDetail(order: RepairOrder(raw:raw))
        func optional(_ load: () async throws -> [CampusJSON]) async throws -> [CampusJSON] {
            do { return try await load() }
            catch CampusError.sessionExpired { throw CampusError.sessionExpired }
            catch { detail.incomplete = true; return [] }
        }
        let actions = try await optional {
            let node = repairText(try await readRPC("/v2/workorder/orderConfig/getNodeByOrder",[item.id]))
            guard !node.isEmpty else { return [] }
            raw["node_id"] = node
            return repairRows(try await readRPC("/v2/workorder/action/list",[node,item.id])).filter {
                !$0.field("id").isEmpty && !$0.display("display_name","name").isEmpty
            }
        }
        let logs = try await optional {
            let relation: CampusJSON = ["ids":[item.id],"relationType":Self.relation,"type":"oneof"]
            let params: CampusJSON = ["filter":["relation":[relation]],"orders":repairSort("create_time","desc")]
            return repairRows(try await readRPC("/v2/cmdb/ci/list",[Self.logType,params]))
        }
        let catalog = raw.ref("service_catalog").or(item.catalog?.id ?? "")
        let fields = try await optional {
            let config = try await construct(catalog,id:item.id,creator:raw.ref("create_user"))
            return repairRows(config["components"])
        }
        // 维修完成字段在申请表可能隐藏，仍需读取到详情中。
        let visible = fields.map(RepairField.init).filter { !$0.id.isEmpty && (!$0.hidden || $0.label.contains("处理完成")) }
        let uploads = visible.filter { $0.upload || $0.label.contains("处理完成图片") }.map(\.id)
        var attachments = [CampusJSON]()
        var keys = Set<String>()
        let completedKeys = ["scclwctp","scchlwchtp","clwctp","scchlwctp","scclwchtp","上传处理完成图片"]
        for key in completedKeys + ["scwttp","zjsmj","uploadimage","wxtp","cltp","wxjg_tp"] + uploads {
            guard keys.insert(key).inserted, key == "scwttp" || !repairRows(raw[key]).isEmpty || raw.integer(key) > 0 || uploads.contains(key) else { continue }
            let fetched = try await optional { try await files(item.id,key) }
            for var file in repairRows(raw[key]) + fetched {
                file["_field"] = key
                file["_label"] = visible.first { $0.id == key }?.label ?? (completedKeys.contains(key) ? "上传处理完成图片" : "")
                attachments.append(file)
            }
        }
        return RepairDetail(order: RepairOrder(raw:raw), actions:actions, logs:logs, fields:visible,
                            files:attachments, incomplete:detail.incomplete)
    }

    func upload(_ form: RepairForm, field: String, file: ServiceFile) async throws -> CampusJSON {
        guard file.mime.hasPrefix("image/"), !file.data.isEmpty else { throw ServiceMessage("请选择图片") }
        guard file.data.count <= 12 * 1024 * 1024 else { throw ServiceMessage("图片超过 12 MB") }
        let params = ["fileName":"uploadFile","subsystem":"eui","instance":form.id + "-" + field]
        let body = ServiceBody.multipart(params, key:"uploadFile", file:file)
        let url = URL(string: Self.rpcPath + "?tm=\(SchoolDate.millis)&method=/v2/file/upload")!
        let page = try await client.request(url, hosts:["bxpt.hunau.edu.cn"], headers:headers, body:body, timeout:25)
        let result = try Self.decode(page.text())
        let value = result["result"] as? CampusJSON ?? result
        let id = value.field("id")
        guard !id.isEmpty else { throw CampusError.invalidResponse }
        let description = "\(name.or("用户"))在“开始“节点，上传附件$$\"\(file.name)\"$$<<rpc?method=/v2/file/download&id=\(id)>>"
        let log = ["type":Self.logType,"create_user":uid,"description":description]
        if let logID = try? await rpc("/v2/cmdb/ci/create",[log]), !(logID is NSNull) {
            let link: CampusJSON = ["type":Self.relation,"source":form.id,"destination":logID]
            _ = try? await rpc("/v2/cmdb/relation/create",[link])
        }
        return value
    }
    func delete(_ id: String) async throws {
        if try await rpc("/v2/file/deleteById",[id]) as? Bool == false { throw ServiceMessage("附件删除失败") }
    }
    func image(_ id: String) async throws -> Data {
        guard let url = URL(string: Self.rpcPath + "?method=/v2/file/download&id=" + id.queryValue) else { throw CampusError.invalidURL }
        let page = try await client.request(url, hosts:["bxpt.hunau.edu.cn"], headers:headers, timeout:25)
        if page.response.mimeType?.contains("html") == true { throw CampusError.sessionExpired }
        guard page.data.count <= 12 * 1024 * 1024 else { throw ServiceMessage("图片超过 12 MB") }
        return page.data
    }
}
