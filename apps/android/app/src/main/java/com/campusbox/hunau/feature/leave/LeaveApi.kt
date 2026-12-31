package com.campusbox.hunau.feature.leave

import com.campusbox.hunau.app.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

private const val HOST = "xgxt.hunau.edu.cn"
private const val ROOT = "https://$HOST/"
private const val PAGE = "${ROOT}wap/menu/student/leave/qjsq"
private const val APPLY = "student/leave/apply_stu"

internal data class Choice(val id: String, val label: String, val children: List<Choice> = emptyList())
internal data class Extra(val name: String, val label: String, val required: Boolean, val options: List<Choice>, val initial: String)
internal data class FormSpec(
    val hidden: Map<String,String> = emptyMap(),
    val extras: List<Extra> = emptyList(),
    val fileRequired: Boolean = false,
    val accept: String = ""
)

internal fun parseSpec(html: String): FormSpec {
    val doc = Jsoup.parse(html)
    val form = doc.select("form").firstOrNull { it.selectFirst("[name=qjsy],[name=qjyy]") != null }
        ?: doc.selectFirst("body") ?: return FormSpec()
    val file = form.selectFirst("input[type=file][name=pathFile]")
    val hidden = mutableMapOf<String,String>()
    val extras = mutableListOf<Extra>()
    val controls = form.select("input[name],textarea[name],select[name]").filterNot { it.hasAttr("disabled") }
    val managed = setOf("", "operationType", "id", "qjlxM.dm", "qjlx", "lx", "qjlb", "qjsy", "qjyy",
        "kssj", "jssj", "ts", "jsTs", "hour", "jsHour", "lxr", "lxrdh", "txry", "lxInd", "mdd",
        "lxqx.dm", "lxMdd", "huisusheInd", "lxBz", "chushiInd", "chushengInd", "pathFile",
        "pathFile_upload_file_hid_input")
    for ((name, group) in controls.groupBy { it.attr("name") }) {
        if (name in managed) continue
        val field = group.first()
        val type = field.attr("type")
        if (type == "hidden") {
            if (form.tagName() == "form") hidden[name] = field.`val`()
            continue
        }
        if (type in setOf("file","password","submit","button","reset") || field.hasAttr("readonly")) continue
        val label = form.select("label[for]").firstOrNull { field.id().isNotEmpty() && it.attr("for") == field.id() }?.text()
            ?: field.attr("placeholder").ifBlank { field.attr("title") }
        val required = field.hasAttr("required") || label.contains('*')
        if (label.isBlank() && !required && form.tagName() != "form") continue
        val options = if (type == "radio" || type == "checkbox") group.map {
            Choice(it.`val`(), it.closest("label")?.text() ?: it.`val`())
        } else field.select("option[value]").map { Choice(it.`val`(), it.text()) }.filter { it.id.isNotBlank() }
        val initial = if (type in listOf("radio","checkbox")) group.firstOrNull { it.hasAttr("checked") }?.`val`().orEmpty()
            else field.`val`()
        extras += Extra(name,label.ifBlank { name },required,options,initial)
    }
    return FormSpec(hidden,extras,file?.hasAttr("required") == true,file?.attr("accept").orEmpty())
}

internal fun choices(array: JSONArray): List<Choice> = (0 until array.length()).map { i ->
    val item = array.getJSONObject(i)
    Choice(item.getString("id"),item.optString("text").ifBlank { item.optString("name") },
        item.optJSONArray("children")?.let(::choices).orEmpty())
}.filter { it.id.isNotBlank() && it.label.isNotBlank() }

internal fun duration(day: Int, hour: Int) = buildString {
    if (day > 0) append("${day}天")
    if (hour > 0) append("${hour}小时")
}

internal data class LeaveRecord(val fields: Map<String,String>) {
    val id = fields["ID"].orEmpty()
    private val stage = fields["SHZT"].orEmpty().trim()
    private val stageName = fields["SHZTMC"].orEmpty().trim()
    private val result = fields["SHJGMC"].orEmpty().trim()
    private val pending = stage in setOf("0", "8") || stageName in setOf("待审核", "审核中")
    val returned = "退回" in stageName || "退回" in result
    val rejected = returned || listOf("未通过", "不通过", "驳回", "拒绝", "不同意", "未获通过").any {
        result.contains(it) || stageName.contains(it)
    }
    val approved = !pending && !rejected && when {
        result.isNotEmpty() -> result in setOf("通过", "已通过", "审核通过", "审批通过")
        stageName in setOf("已通过", "审核通过", "已审核·已通过", "已审核·通过") -> true
        else -> (stage == "9" || stageName == "已审核") && fields["SHJG"]?.trim() == "1"
    }
    val reportUrl: HttpUrl? get() = id.takeIf { approved && it.isNotBlank() }?.let {
        (ROOT + "content/student/leave/stu/apply/myreport").toHttpUrl()
            .newBuilder().addQueryParameter("dm", it).build()
    }
    val type = fields["LXMC"].orEmpty().ifBlank { "请假申请" }
    val start = fields["KSSJ"].orEmpty()
    val end = fields["JSSJ"].orEmpty()
    val reason = fields["QJSY"].orEmpty().ifBlank { fields["QJYY"].orEmpty() }
    val length = duration(fields["TS"]?.toIntOrNull() ?: 0, fields["HOUR"]?.toIntOrNull() ?: 0)
    val canCancel = id.isNotBlank() && !rejected &&
        (stage == "0" || (stage.isBlank() && stageName == "待审核")) &&
        (stageName.isBlank() || stageName == "待审核")
    val canEdit = canCancel || (returned && id.isNotBlank())
    val status = when {
        rejected -> listOf(stageName.ifBlank { "已审核" }, result).filter { it.isNotBlank() }.distinct().joinToString("·")
        approved -> "已审核·" + result.ifBlank { "已通过" }
        stage == "0" -> "待审核"
        stage == "8" -> "审核中"
        else -> listOf(stageName.ifBlank { if (stage == "9") "已审核" else "状态未知" }, result)
            .filter { it.isNotBlank() }.joinToString("·")
    }

    fun withDetail(detail: Map<String,String>): LeaveRecord {
        val nonEmpty = detail.filterValues { it.isNotBlank() }
        require(nonEmpty["ID"] == null || nonEmpty["ID"] == id)
        return LeaveRecord(fields + nonEmpty)
    }
}

internal fun JSONObject.valuesMap() = keys().asSequence().filterNot { isNull(it) }
    .associate { it.uppercase() to getString(it) }

internal fun leaveBody(fields: Map<String,String>, file: Pair<String,RequestBody>?): RequestBody =
    if (fields["operationType"] == "Update" && file == null) {
        FormBody.Builder().apply {
            fields.forEach { (key, value) -> add(key, value) }
            add("pathFile", "")
        }.build()
    } else
    MultipartBody.Builder().setType(MultipartBody.FORM).apply {
        fields.forEach { (k,v) -> addFormDataPart(k,v) }
        if (file != null) addFormDataPart("pathFile",file.first,file.second)
        addFormDataPart("pathFile_upload_file_hid_input", if (file == null) "" else "1_1")
    }.build()

internal class LeaveApi(private val session: CampusSession) {
    private val client = appHttpClientBuilder().cookieJar(session).followRedirects(false)
        .retryOnConnectionFailure(false).build()

    private fun login() {
        val (url, _) = session.page("https://$SSO/cas/login?service=${encode(ROOT)}".toHttpUrl())
        if (url.host != HOST) throw SessionExpired()
    }

    private fun recover(student: Long, revision: Long) {
        session.renewStudent(student) {
            try { login() } catch (_: SessionExpired) {
                session.renewIfUnchanged(revision)
                login()
            }
        }
    }

    internal fun request(path: String, params: Map<String,String> = emptyMap(), body: RequestBody? = null, referer: String = PAGE, singleWrite: Boolean = false): String {
        // 问卷写入不能经全局登录拦截器重放，超时后由页面查列表核对。
        val transport = if (singleWrite) appHttpClientBuilder().cookieJar(session)
            .followRedirects(false).retryOnConnectionFailure(false).build() else client
        val url = (ROOT + "content/" + path).toHttpUrl().newBuilder().apply {
            params.forEach { (k,v) -> addQueryParameter(k,v) }
            addQueryParameter("_t_s_",System.currentTimeMillis().toString())
        }.build()
        val req = Request.Builder().url(url).header("Referer",referer).header("X-Requested-With","XMLHttpRequest")
            .header("Accept","*/*").apply { if (body != null) post(body) }.build()
        val student = session.studentRevision
        val revision = session.revision
        repeat(2) { attempt ->
            transport.newCall(req).execute().use { response ->
                val data = response.body?.string().orEmpty().trim()
                // 网关超时也可能返回 HTML，保留 HTTP 状态供只读请求判断是否重试。
                if (response.code == 408 || response.code >= 500) throw com.campusbox.hunau.app.ServiceHttpError(response.code)
                if (response.isRedirect || response.code in setOf(401,403) || data.contains("请重新登录") || data.contains("未登录") || data.startsWith("<") || data.startsWith("cas/login")) {
                    if (attempt > 0 || body != null || singleWrite) throw SessionExpired()
                } else {
                    if (!response.isSuccessful) throw com.campusbox.hunau.app.ServiceHttpError(response.code)
                    return data
                }
            }
            recover(student,revision)
        }
        throw SessionExpired()
    }

    fun download(row: LeaveRecord, save: (ResponseBody) -> Unit) {
        val url = requireNotNull(row.reportUrl)
        val request = Request.Builder().url(url).header("Referer", PAGE).build()
        val student = session.studentRevision
        val revision = session.revision
        repeat(2) { attempt ->
            client.newCall(request).execute().use { response ->
                val head = response.peekBody(2048).string()
                val loginPage = head.contains("cas/login", true) || head.contains("统一身份认证")
                if (!response.isRedirect && response.code != 401 && !loginPage) {
                    if (response.code != 200) throw CampusException("无法下载请假条，请检查审批状态")
                    save(response.body ?: throw CampusException("请假条内容为空"))
                    return
                }
                if (attempt > 0) throw SessionExpired()
            }
            recover(student,revision)
        }
    }

    fun list(): List<LeaveRecord> {
        val data = JSONObject(request("tabledata/$APPLY",mapOf(
            "bSortable_0" to "false","bSortable_1" to "false","iSortingCols" to "1",
            "iDisplayStart" to "0","iDisplayLength" to "50","iSortCol_0" to "3","sSortDir_0" to "desc"
        ))).getJSONArray("aaData")
        return (0 until data.length()).map { LeaveRecord(data.getJSONObject(it).valuesMap()) }
            .sortedByDescending { it.start }
    }

    fun detail(row: LeaveRecord): LeaveRecord {
        require(row.id.isNotBlank() && row.id !in listOf(".",".."))
        val data = JSONObject(request("$APPLY/${encode(row.id)}"))
        val fields = data.valuesMap().toMutableMap()
        for (key in listOf("shzt", "shjg")) {
            val node = data.optJSONObject(key) ?: continue
            val code = key.uppercase()
            fields.remove(code)
            if (!node.isNull("dm")) fields[code] = node.optString("dm")
            if (!node.isNull("mc")) fields[code + "MC"] = node.optString("mc")
        }
        for (key in listOf("qjlxM", "lxqx")) {
            data.optJSONObject(key)?.let { node ->
                node.optString("dm").takeIf { it.isNotBlank() }?.let { fields[key.uppercase() + ".DM"] = it }
            }
        }
        return row.withDetail(fields)
    }

    fun form(): Triple<List<Choice>,List<Choice>,FormSpec> {
        val types = choices(JSONArray(request("json/selects",mapOf("name" to "MsDict","paramValue" to "DM_SF_QJLX"))))
        val regions = choices(JSONArray(request("json/selects/wap/ssx",mapOf("xian_allow_empty" to "0"))))
        if (types.isEmpty()) throw CampusException("请假选项为空，请重试")
        val (url, html) = session.page(PAGE.toHttpUrl())
        if (url.host != HOST) throw SessionExpired()
        return Triple(types,regions,parseSpec(html))
    }

    fun calculate(start: String, end: String): Pair<Int,Int> {
        val data = JSONObject(request("student/leave/calculate",mapOf("kssj" to start,"jssj" to end)))
        val days = data.optInt("day",data.optInt("days",0))
        val hours = data.optInt("hour",data.optInt("hours",0))
        if (days < 0 || hours < 0 || days + hours == 0) throw CampusException("请假时长无效，请检查时间")
        return days to hours
    }

    fun submit(fields: Map<String,String>, file: Pair<String,RequestBody>?) {
        val result = JSONObject(request(APPLY,body = leaveBody(fields,file)))
        if (!result.getBoolean("result")) throw Rejected(result.optJSONArray("errorInfoList")?.optString(0)
            ?.takeIf { it.isNotBlank() } ?: result.optString("msg","提交失败，请检查申请信息"))
    }

    fun cancel(row: LeaveRecord) {
        require(row.canCancel)
        val data = request("$APPLY/del",body = FormBody.Builder().add("dm", row.id).build())
        if (data != "true") {
            val message = if (data.startsWith("{")) JSONObject(data).optString("msg") else ""
            throw Rejected(message.ifBlank { "删除失败，请刷新核对审核状态" })
        }
    }
}

internal class Rejected(message: String): CampusException(message)
