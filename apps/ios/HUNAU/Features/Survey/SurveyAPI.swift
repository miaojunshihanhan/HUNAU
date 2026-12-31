import Foundation

private nonisolated let surveyPath = "fwk/wjdc/stu/"
nonisolated let surveyPage = "https://xgxt.hunau.edu.cn/wap/menu/fwk/wjdc/stu/xs_wjdc"


// 网络错误和会话恢复由 StudentClient.read 处理。只对问卷内容缺失或 JSON 截断补读一次，不重发提交。
nonisolated func readSurvey<T: Sendable>(_ load: @Sendable () async throws -> T) async throws -> T {
    do {
        return try await load()
    } catch CampusError.invalidResponse {
        // 返回了 JSON，但缺少列表或题目等必要字段。
    } catch let error as CocoaError where error.code == .propertyListReadCorrupt {
        // JSONSerialization 无法解析空正文或截断的 JSON。
    }
    try await Task.sleep(for: .milliseconds(400))
    return try await load()
}

extension StudentClient {
    func surveys() async throws -> [SurveyRow] {
        try await readSurvey { try await loadSurveys() }
    }

    func loadSurveys() async throws -> [SurveyRow] {
        let query = "bSortable_0=false&bSortable_1=false&iSortingCols=1&iDisplayStart=0&iDisplayLength=50&iSortCol_0=3&sSortDir_0=desc"
        let url = try endpoint("tabledata/" + surveyPath + "xs_wjdc", query)
        let data = try await read(url, referer: surveyPage).text().object()
        guard let list = data["aaData"] as? [CampusJSON] else { throw CampusError.invalidResponse }
        return list.map { r in
            SurveyRow(task: r.field("TASK_TIME_M"), title: r.field("MC"), start: r.field("KSSJ"), end: r.field("JSSJ"),
                      done: ["ZT","SHZT","DONE_IND"].contains { ["1","true","y","已提交"].contains(r.field($0).lowercased()) })
        }
    }

    func paper(_ row: SurveyRow) async throws -> SurveyPaper {
        guard !row.task.isEmpty else { throw CampusError.invalidResponse }
        return try await readSurvey { try await loadPaper(row) }
    }

    func loadPaper(_ row: SurveyRow) async throws -> SurveyPaper {
        let url = try endpoint("json/" + surveyPath + "ks_sj/sjvo", "tasktime=" + row.task.queryValue + "&busType=")
        let data = try await read(url, referer: surveyPage).text().object()
        guard let list = data["stList"] as? [CampusJSON], !list.isEmpty else { throw CampusError.invalidResponse }
        let fields = try list.map(SurveyField.init)
        guard Set(fields.map(\.id)).count == fields.count else { throw CampusError.invalidResponse }
        return SurveyPaper(row: row, key: data.field("jgM"), allowed: ["1","true"].contains(data.field("canSubmit").or("1")), fields: fields)
    }

    func submit(_ paper: SurveyPaper) async throws -> Bool {
        guard paper.editable, !paper.key.isEmpty else { throw CampusError.invalidResponse }
        // 多选必须重复题目字段，不能用字典编码。
        var pairs = [String]()
        for field in paper.fields {
            for value in field.answers.isEmpty ? [""] : field.answers {
                pairs.append(field.id.queryValue + "=" + value.queryValue)
            }
        }
        pairs.append("ks_jgdm=" + paper.key.queryValue + "&wzDz=&wzZb=&wzLy=&operationType=")
        let body = ServiceBody(data: Data(pairs.joined(separator: "&").utf8), type: "application/x-www-form-urlencoded")
        let url = try endpoint(surveyPath + "ks_sj/submit")
        let headers = ["Referer":surveyPage, "X-Requested-With":"XMLHttpRequest"]
        let data = try await client.request(url, hosts: ["xgxt.hunau.edu.cn"], headers: headers, body: body).text().object()
        guard let result = data["result"] as? Bool else { throw CampusError.invalidResponse }
        return result
    }
}
