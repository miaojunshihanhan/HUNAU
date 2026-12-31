package com.campusbox.hunau.feature.repair

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.util.Base64
import java.util.concurrent.TimeUnit

private const val BASE = "https://bxpt.hunau.edu.cn"
private const val RPC = "$BASE/relax/mobile/rpc"
private const val LOG = "737fb2a0-a9a5-41fd-b36f-d32d604e2128"
private const val REL = "42e2bb1d-2d74-4cc7-a53b-ba5413b14792"
internal data class Detail(val order: Order, val actions: List<JSONObject>, val logs: List<JSONObject>,
                           val files: List<JSONObject>, val incomplete: Boolean, val fields: List<Field> = emptyList())
internal data class Choice(val value: String, val label: String)

internal class RepairApi(private val session: CampusSession, private val holder: String, private val number: String = session.account) {
    private val http = appHttpClientBuilder(session).cookieJar(session).followRedirects(false)
        .retryOnConnectionFailure(false).readTimeout(25,TimeUnit.SECONDS).build()
    private var uid = ""
    private var name = holder
    fun close() = http.dispatcher.cancelAll()

    private fun request(url: String) = Request.Builder().url(url).header("Origin",BASE)
        .header("Referer","$BASE/relax/mobile/index.html").header("X-Requested-With","XMLHttpRequest")
        .header("X-User-Lang","zh-CN")

    private fun send(req: Request): JSONObject = http.newCall(req).execute().use { response ->
        val raw = response.body!!.string().trim()
        if (response.code in setOf(401,403) || response.isRedirect || raw.startsWith("<")) throw SessionExpired()
        if (!response.isSuccessful) throw com.campusbox.hunau.core.network.ServiceHttpError(response.code)
        val body = JSONObject(if (raw.startsWith("{")) raw else String(Base64.getDecoder().decode(raw),Charsets.UTF_8))
        if (!body.isNull("error")) {
            val err = body.optJSONObject("error")
            val message = err?.first("message","data") ?: body.first("error")
            if (err?.first("code") in listOf("401","403") || Regex("未登录|未授权|会话已|not login",RegexOption.IGNORE_CASE).containsMatchIn(message))
                throw SessionExpired()
            throw CampusException(message.take(120).ifBlank { "报修平台拒绝了请求" })
        }
        body
    }

    private fun rpc(path: String, params: JSONArray? = null): Any? {
        val body = obj("jsonrpc" to "2.0","method" to path,"id" to "1","params" to params).toString().replace("\\/","/")
        val now = System.currentTimeMillis()
        val req = request("$RPC?p=${encode(path)}&t=$now").header("X-SR-A",stamp(body,now))
            .post(body.toRequestBody("application/json".toMediaType())).build()
        return send(req).get("result").takeUnless { it == JSONObject.NULL }
    }

    private fun identify(): Boolean {
        val identity = rpc("/v2/login/isAuthenticated") as? JSONObject ?: return false
        uid = identity.first("id")
        name = holder.ifBlank { identity.first("real_name","display_name","xm","realName","name") }
        return uid.isNotBlank()
    }

    private fun exchangeRepairSession(): Boolean {
        uid = ""
        session.clearRepairCookies()
        val service = encode("http://bxpt.hunau.edu.cn/relax/sso/cas/login")
        try {
            session.page("https://$SSO/cas/login?service=$service".toHttpUrl())
        } catch (_: SessionExpired) {
            return false
        }
        return try {
            identify()
        } catch (_: SessionExpired) {
            false
        }
    }

    @Synchronized private fun authenticate(force: Boolean) {
        if (!force && (uid.isNotEmpty() || runCatching { identify() }.getOrDefault(false))) return
        val revision = session.revision
        if (exchangeRepairSession()) return
        // The subsystem ticket failed. Refresh the global SSO session, then
        // exchange a fresh ticket exactly once, matching chilleast_core's
        // RepairGateway reauthentication path.
        session.renewIfUnchanged(revision)
        if (!exchangeRepairSession()) throw SessionExpired()
    }

    // Retry only read operations after CAS exchange.
    fun <T> read(block: RepairApi.() -> T): T {
        authenticate(false)
        return try { block() } catch (_: SessionExpired) {
            authenticate(true)
            block()
        }
    }

    fun validateDate(params: JSONArray): JSONObject {
        val body = obj("jsonrpc" to "2.0","method" to "/v2/workorder/formRule/execute",
            "id" to 1,"params" to params).toString().replace("\\/","/")
        val now = System.currentTimeMillis()
        val req = request("$BASE/relax/rpc?tm=$now").header("Referer","$BASE/relax/").header("X-SR-A",stamp(body,now))
            .post(body.toRequestBody("application/json".toMediaType())).build()
        return send(req).getJSONObject("result").also { it.getJSONObject("validate").getJSONArray("form") }
    }

    fun schedule(form: Form, snapshot: Map<String,Any>, slot: Field?): Availability {
        val result = validateDate(form.dateChange(snapshot))
        val message = dateValidation(result)
        val filter = result.opt("fields").rows().find { it.first("name") == "yywxsj" }?.optJSONObject("filter")
        val excluded = filter?.optJSONObject("filter")?.optJSONObject("attribute")?.opt("and").rows()
            .mapNotNull { it.optJSONObject("simple") }
            .filter { it.first("operator") == "notin" && it.first("name") == "name" }
            .flatMap {
                val codes = it.getJSONArray("value")
                (0 until codes.length()).map { i -> codes.getString(i) }
            }.toSet()
        if (message.isNotBlank()) return availability(message,emptyList(),excluded)
        if (slot == null || filter == null) throw CampusException("未获取到预约时段规则，请重新查询")
        return availability(message,choices(slot,"","",""),excluded)
    }

    fun orders(folder: Folder, page: Int): List<Order> {
        val result = rpc(folder.method,folder.query(uid,page)) as JSONObject
        return result.getJSONArray("data").rows().map(::Order)
    }

    private fun data(order: Order, fallback: String = "") =
        rpc("/v2/workorder/data/getById",arr(order.type.ifBlank { fallback },order.id)) as JSONObject

    fun form(c: Catalog, draft: Order?): Form {
        val id = draft?.id ?: rpc("/v2/cmdb/ci/id",arr()).display()
        val info = rpc("/v2/workorder/serviceitem/card/getMobileCatalogById",arr(c.id)) as JSONObject
        val result = rpc("/v2/workorder/view/form/getNotRelationOrderForm",
            arr(c.id,"apply",obj("create_user" to null,"id" to id,"service_catalog" to c.id)))
        val construct = JSONObject(result.rows().first().get("constructData").toString())
        val type = construct.first("ciType").ifBlank { info.ref("type") }
        val node = rpc("/v2/workorder/orderConfig/getNodeByServiceCatalog",arr(c.id)).display()
        require(id.isNotBlank() && node.isNotBlank() && type.isNotBlank())
        val actions = rpc("/v2/workorder/action/list",arr(node,"")).rows()
        val initial = obj("id" to id,"type" to type,"source" to "mobile","priority_group" to "2",
            "apply_user" to uid,"xm" to name,"xgh" to number)
        if (draft != null) {
            initial.merge(draft.raw).merge(data(draft,type)).put("id",id)
            if (initial.isNull("wtmsh")) initial.put("wtmsh",draft.description)
        }
        return Form(c,initial,node,construct,actions,type).also {
            for (field in it.fields) {
                if (initial.first(field.key).isNotEmpty() || field.choice) continue
                when (field.label.filter { it.isLetter() }) {
                    "姓名","报修人姓名","申请人姓名","联系人姓名" -> initial.put(field.key,name)
                    "学号","学工号","工号","学号工号","工号学号","报修人学号" -> initial.put(field.key,number)
                }
            }
            if (it.fields.none { f -> !f.hidden }) throw CampusException("报修表单缺少可用字段")
        }
    }

    fun choices(field: Field, query: String, parent: String, parentLabel: String, project: String = ""): List<Choice> {
        if (field.building && field.parent.isNotBlank() && parent.isBlank()) return emptyList()
        field.fixed()?.let { return it }
        val m = field.meta
        val reference = field.editor == "reference" && (!field.slot || m.ref("lookupType").isBlank())
        val type = if (reference) m.ref("referenceType").ifBlank { m.ref("reference") } else m.first("lookupType","reference","referenceType")
        val slotType = if (field.slot) listOf("lookupType","lookup_type","reference","referenceType")
            .firstNotNullOfOrNull { m.ref(it).takeIf(String::isNotBlank) } else null
        val local = m.opt("options").rows().ifEmpty { m.opt("items").rows() }
        val filter = obj("query" to query)
        val criteria = arr()
        val filterParkLocally = field.parkBuilding && parent.isNotBlank() &&
            m.first("parentAttribute") in listOf("", "quyu")
        if (field.facility) {
            val filters = facilityFilters(project, parent)
            if (filters.isEmpty()) return emptyList()
            filters.forEach { (key, value) -> criteria.put(condition(key,"eq",value)) }
        } else if (!field.slot && parent.isNotBlank() && !filterParkLocally) {
            val attribute = m.first("parentAttribute").ifBlank { if (field.building) "quyu" else field.parent }
            criteria.put(condition(attribute,"eq",parent))
        }
        fun pages(fetch: (Int) -> List<JSONObject>): List<JSONObject> {
            val rows = fetch(1).toMutableList()
            if (!filterParkLocally || rows.size < 100) return rows
            val seen = rows.mapTo(mutableSetOf()) { it.toString() }
            var page = 2
            while (true) {
                val batch = fetch(page++)
                if (!rows.addAll(batch.filter { seen.add(it.toString()) }) || batch.size < 100) break
            }
            return rows
        }
        val items = when {
            local.isNotEmpty() && !field.facility -> local.filter { field.building || field.slot || parent.isBlank() || it.first("parent","parentId") in listOf("",parent) }
            field.slot && !reference -> {
                val dictionary = slotType ?: throw CampusException("平台未返回预约时段字典")
                criteria.put(condition("lookup_type","eq",dictionary))
                filter.put("attribute",obj("and" to criteria))
                rpc("/v2/cmdb/meta/lookup/page",arr(obj("orders" to sort("index"),"filter" to filter,
                    "pageSize" to 100,"pageIndex" to 1))).rows()
            }
            type.isBlank() -> throw CampusException("平台未提供可选项")
            reference -> {
                if (criteria.length() > 0) filter.put("attribute",obj("and" to criteria))
                fun params(page: Int) = arr(type,obj("pageSize" to 100,"pageIndex" to page,"orders" to sort("display_name"),"filter" to filter))
                try { pages { rpc("/v2/cmdb/ci/page",params(it)).rows() } }
                catch (e: CampusException) {
                    if (e is SessionExpired) throw e
                    pages { rpc("/v2/cmdb/ci/list",params(it)).rows() }
                }
            }
            else -> {
                criteria.put(condition("lookup_type","eq",type))
                m.optJSONArray("notInNames")?.let { criteria.put(condition("name","notin",it)) }
                filter.put("attribute",obj("and" to criteria))
                pages { page -> rpc("/v2/cmdb/meta/lookup/page",arr(obj("orders" to sort("index"),"filter" to filter,
                    "pageSize" to 100,"pageIndex" to page))).rows() }
            }
        }
        return items.filter { row ->
            when {
                field.building && parent.isNotBlank() && (local.isNotEmpty() || filterParkLocally) -> {
                    val keys = listOf(m.first("parentAttribute"),field.parent,"quyu","yuanqu","szyq","ssyq","yq","area","region","campus","qy","ssqy","parentId","parent")
                    val links = keys.filter { it.isNotBlank() }.flatMap {
                        listOf(row.ref(it),row.first(it),row.optJSONObject(it)?.display().orEmpty(),row.optJSONObject(it)?.first("name","value").orEmpty())
                    }.filter { it.isNotBlank() }
                    buildingMatches(parentLabel,parent,links,row.first("name_path") + row.display())
                }
                else -> true
            }
        }.map { Choice(if (field.key == "yywxsj") it.first("name","value","id") else if (reference) it.first("id") else it.first("value","name","id"),it.display()) }
            .filter { it.value.isNotBlank() && it.label.contains(query,true) }
    }

    fun files(id: String, key: String) = rpc("/v2/file/list",arr(obj("filter" to
        obj("attribute" to condition("instance","eq","$id-$key")),"orders" to sort("create_time")))).rows()

    fun detail(item: Order): Detail {
        val raw = obj().merge(item.raw).merge(data(item))
        var incomplete = false
        fun optional(load: () -> List<JSONObject>) = try { load() } catch (e: Exception) {
            if (e is SessionExpired) throw e
            incomplete = true
            emptyList<JSONObject>()
        }
        val actions = optional {
            val node = rpc("/v2/workorder/orderConfig/getNodeByOrder",arr(item.id)).display()
            if (node.isBlank()) emptyList() else {
                raw.put("node_id",node)
                rpc("/v2/workorder/action/list",arr(node,item.id)).rows().filter { it.first("id").isNotEmpty() && it.first("display_name","name").isNotEmpty() }
            }
        }
        val logs = optional {
            val relation = obj("ids" to arr(item.id),"relationType" to REL,"type" to "oneof")
            rpc("/v2/cmdb/ci/list",arr(LOG,obj("filter" to obj("relation" to arr(relation)),
                "orders" to sort("create_time","desc")))).rows()
        }
        val catalog = raw.ref("service_catalog").ifBlank { item.catalog?.id.orEmpty() }
        val fields = optional {
            val result = rpc("/v2/workorder/view/form/getNotRelationOrderForm",
                arr(catalog,"apply",obj("id" to item.id,"service_catalog" to catalog,"create_user" to raw.ref("create_user"))))
            JSONObject(result.rows().first().get("constructData").toString()).opt("components").rows()
        }.map(::Field).filter { it.key.isNotBlank() && (!it.hidden || "处理完成" in it.label) }
        // 申请表常把维修人员填写的字段隐藏，详情仍需按实际字段名查询附件。
        val completedPhotos = fields.filter { "处理完成图片" in it.label }.map { it.key }
        val completionKeys = listOf("scclwctp","scchlwchtp","clwctp","scchlwctp","scclwchtp","上传处理完成图片")
        val keys = (completedPhotos + completionKeys + listOf("scwttp","zjsmj","uploadimage","wxtp","cltp","wxjg_tp") +
            fields.filter { it.upload }.map { it.key }).distinct()
        val attachments = keys.filter { it == "scwttp" || it in completedPhotos || raw.opt(it).rows().isNotEmpty() || raw.optInt(it) > 0 || fields.any { f -> f.upload && f.key == it } }
            .flatMap { key ->
                val label = fields.find { it.key == key }?.label.orEmpty().ifBlank {
                    if (key in completionKeys) "上传处理完成图片" else ""
                }
                (raw.opt(key).rows() + optional { files(item.id,key) }).map { file ->
                    obj().merge(file).put("_field",key).put("_label",label)
                }
            }
        return Detail(Order(raw),actions,logs,attachments,incomplete,fields)
    }

    fun execute(params: JSONArray) {
        val result = rpc("/v2/workorder/action/executeWithValidate",params) as JSONObject
        if (!result.optBoolean("state")) throw CampusException(result.first("error","message").take(120).ifBlank { "操作未成功，请检查表单或工单状态" })
    }
    fun act(order: Order, action: JSONObject) = execute(order.actionParams(action,name,session.account))

    fun upload(form: Form, key: String, bytes: ByteArray, mime: String): JSONObject {
        val filename = "repair-${System.currentTimeMillis()}.${mime.substringAfter('/').filter { it.isLetterOrDigit() }}"
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("uploadFile",filename,bytes.toRequestBody(mime.toMediaType()))
            .addFormDataPart("fileName","uploadFile").addFormDataPart("subsystem","eui")
            .addFormDataPart("instance","${form.id}-$key").build()
        val result = send(request("$RPC?tm=${System.currentTimeMillis()}&method=/v2/file/upload").post(body).build())
        val file = result.optJSONObject("result") ?: result
        val id = file.getString("id")
        runCatching {
            val description = "${name.ifBlank { "用户" }}在“开始“节点，上传附件\$\$\"$filename\"\$\$<<rpc?method=/v2/file/download&id=$id>>"
            val log = rpc("/v2/cmdb/ci/create",arr(obj("type" to LOG,"create_user" to uid,"description" to description)))
            if (log != null) rpc("/v2/cmdb/relation/create",arr(obj("type" to REL,"source" to form.id,"destination" to log)))
        }
        return file
    }
    fun delete(id: String) {
        if (rpc("/v2/file/deleteById",arr(id)) == false) throw CampusException("附件删除失败")
    }
    fun image(id: String): ByteArray {
        val req = request("$RPC?method=/v2/file/download&id=${encode(id)}").build()
        return http.newCall(req).execute().use {
            if (it.isRedirect || it.code in listOf(401,403) || it.header("Content-Type").orEmpty().contains("html")) throw SessionExpired()
            check(it.isSuccessful)
            it.body!!.byteStream().imageBytes()
        }
    }
}

internal fun java.io.InputStream.imageBytes(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        if (out.size() + n > 12 * 1024 * 1024) throw CampusException("图片超过 12 MB")
        out.write(buffer,0,n)
    }
    return out.toByteArray()
}
