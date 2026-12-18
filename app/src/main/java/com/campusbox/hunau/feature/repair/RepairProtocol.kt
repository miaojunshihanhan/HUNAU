package com.campusbox.hunau.feature.repair

import com.campusbox.hunau.feature.mobilePattern

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.*
import java.time.format.DateTimeFormatter

internal data class Catalog(val id: String, val title: String, val subtitle: String, val process: String)
internal val catalogs = listOf(
    Catalog("5bbbaf0a-b7b7-11eb-b305-4bcc6b2984af", "后勤报修", "宿舍、公共设施与生活服务", "4e2cc26d-08b4-4cab-a3a7-fba23a23e11d"),
    Catalog("b4435ca0-99f6-11ec-bf7a-177427586306", "校园网络报修", "无线网络、网线与校园网故障", "d86a31ef-6e54-4da5-8c8f-a881986ec422"),
    Catalog("f11e3e78-9ace-11ec-9f07-f7b2f4ca88d7", "一校通报修", "一卡通、数字校园与信息化设备", "aa21a42a-a2f7-48a7-aae6-fc374e4ebc44"),
    Catalog("ffa62964-9539-11ec-a409-0f7763ad71f7", "业务系统报修", "教务、门户及其他业务系统", "f83a50f6-95f9-41d9-bf27-851f340035a4")
)

internal enum class Folder(val title: String, val method: String) {
    Active("进行中", "/v2/service/portal/workorderData/ongoingPage"),
    Finished("已完成", "/v2/service/portal/workorderData/finishPage"),
    Draft("草稿箱", "/v2/workorder/data/officePage")
}

internal fun obj(vararg entries: Pair<String, Any?>) = JSONObject().apply {
    entries.forEach { (k,v) -> put(k, v ?: JSONObject.NULL) }
}
internal fun arr(vararg values: Any?) = JSONArray().apply { values.forEach { put(it) } }
internal fun Any?.rows(): List<JSONObject> {
    val array = (this as? JSONObject)?.optJSONArray("data") ?: this as? JSONArray ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}
internal fun Any?.display(): String = when (this) {
    null, JSONObject.NULL -> ""
    is JSONObject -> first("display_name", "label", "name", "name_path", "id")
    else -> toString().trim()
}
internal fun JSONObject.first(vararg names: String) =
    names.firstNotNullOfOrNull { opt(it).display().takeIf(String::isNotEmpty) }.orEmpty()
internal fun JSONObject.ref(key: String) = optJSONObject(key)?.first("id","name") ?: first(key)
internal fun JSONObject.merge(other: JSONObject) = apply {
    other.keys().forEach { put(it, other.get(it)) }
}
internal fun stamp(body: String, time: Long) = MessageDigest.getInstance("MD5")
    .digest(("jsonrpc: " + body).toByteArray()).joinToString("") { "%02x".format(it) } + time.toString(16)

internal fun condition(name: String, op: String, value: Any? = null) =
    obj("simple" to obj("name" to name, "operator" to op).put("value", value))
internal fun sort(name: String, direction: String = "asc") = arr(obj("name" to name, "type" to direction))
internal fun Folder.query(uid: String, page: Int): JSONArray {
    val applicant = condition("apply_user","eq",uid)
    val creator = condition("create_user","eq",uid)
    val criteria = when (this) {
        Folder.Draft -> arr(condition("flow_status","eq","NEW"), creator)
        Folder.Active -> arr(condition("id","in-lookup",arr("0","1")), obj("or" to arr(applicant,creator)))
        Folder.Finished -> arr(obj("and" to arr(obj("or" to arr(condition("flow_status","ne","NEW"),
            condition("flow_status","isnull"))), applicant)), condition("close_time","isnotnull"))
    }
    val attrs = arr("id","type","code","service_catalog","apply_description","flow_status",
        "create_time","start_time","classify","dynamic_title")
    if (this != Folder.Finished) attrs.put("apply_user")
    if (this != Folder.Draft) attrs.put("process").put("process_instance_id") else attrs.put("modify_time")
    if (this == Folder.Finished) attrs.put("node_id").put("node_name").put("close_time")
    return arr("37ea4a70-af77-4c1a-9422-7582afc0de41", obj("attributes" to attrs,
        "filter" to obj("attribute" to obj("and" to criteria),"query" to ""),
        "orders" to sort(if (this == Folder.Draft) "create_time" else "start_time","desc"),
        "pageSize" to "10","pageIndex" to page.toString()))
}

private val zone = ZoneId.of("Asia/Shanghai")
internal fun timestamp(value: String): Long? {
    value.toLongOrNull()?.let { return it }
    val iso = value.trim().replace('/', '-').replace(' ', 'T')
    return runCatching {
        if ('T' in iso) LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        else LocalDate.parse(iso).atStartOfDay(zone).toInstant().toEpochMilli()
    }.getOrNull() ?: runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
}
internal fun dateText(value: String, dateOnly: Boolean = false) = timestamp(value)?.let {
    Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern(if (dateOnly) "yyyy-MM-dd" else "yyyy-MM-dd HH:mm"))
} ?: value

internal class Order(val raw: JSONObject) {
    val id = raw.first("id")
    val type = raw.ref("type").ifBlank { raw.first("workorder_type") }
    val description = raw.first("wtmsh","apply_description","description")
    val title = raw.first("dynamic_title","title").ifBlank { description.ifBlank { raw.first("code") } }
    val status = when (val s = raw.first("flow_status","node_name")) {
        "NEW" -> "草稿"
        "CLOSED" -> "已完成"
        else -> s
    }
    val location = raw.first("bxdd","bxddz","gzhdd","gzdd","address","location","xxdz","dd")
    val catalog = catalogs.find { it.id == raw.ref("service_catalog") }
        ?: catalogs.find { it.process == raw.ref("process") }
        ?: run {
            val hint = listOf(raw.first("service_catalog"),raw.first("type"),title).joinToString()
            when {
                "后勤" in hint -> catalogs[0]
                "网络" in hint || "校园网" in hint -> catalogs[1]
                "一校通" in hint || "一卡通" in hint -> catalogs[2]
                "业务" in hint || "信息系统" in hint -> catalogs[3]
                else -> null
            }
        }
    fun actionParams(action: JSONObject, name: String, account: String): JSONArray {
        val node = action.ref("possessor").ifBlank { raw.first("node_id").ifBlank { raw.ref("flow_status") } }
        val data = obj("id" to id, "type" to type, "source" to "mobile",
            "priority_group" to (raw.optJSONObject("priority_group")?.first("name") ?: raw.first("priority_group")).ifBlank { "2" },
            "xm" to raw.first("xm","apply_user").ifBlank { name }, "xgh" to raw.first("xgh").ifBlank { account },
            "lxfs" to raw.first("lxfs","phone"))
        if (description.isNotBlank()) data.put("wtmsh",description)
        if (raw.first("bchshm").isNotEmpty()) data.put("bchshm",raw.first("bchshm"))
        return arr(action.getString("id"),arr(obj("id" to id,"type" to type,"node" to node),data,
            obj("service_catalog" to raw.ref("service_catalog"))),arr())
    }
}

internal class Field(val meta: JSONObject) {
    val key = meta.first("name")
    val label = meta.first("label","name")
    val mobile = key in setOf("lxfs", "phone", "mobile", "sjh") || "手机" in label || "联系电话" in label
    val editor = meta.first("editor")
    val required = meta.optBoolean("required") || meta.optJSONObject("validate")?.optBoolean("required") == true
    val hidden = meta.optBoolean("hidden")
    val readonly = meta.optBoolean("readonly")
    val upload = editor in listOf("upload","image","file") || key in listOf("scwttp","uploadimage","zjsmj")
    val project = label.trim('：',':','*',' ') == "报修项目"
    val area = "报修区域" in label || "所在园区" in label
    val facility = key == "bxd" || "报修设施" in label
    var projectKey = "bxxm"
    val building = "楼栋" in label || "所在楼宇" in label
    var parkBuilding = "所在楼栋" in label
    val choice = key != "yyrq" && (key == "yywxsj" || project || "所在园区" in label || "所在楼栋" in label ||
        editor in listOf("lookup","reference","radiogroup","priority","select"))
    val date = key == "yyrq" || !choice && (editor in listOf("date","datepicker","datetimepicker") ||
        meta.first("dataType") == "DATE" || "日期" in label || key.contains("date",true) || key == "yyrq")
    val booking = date && (key == "yyrq" || "预约" in label)
    val slot = choice && (key == "yywxsj" || key == "yysd" || Regex("预约时|预约段|可选时段").containsMatchIn(label))
    var parent = meta.first("dependsOn","parentField")
    val options get() = meta.opt("options").rows().ifEmpty { meta.opt("items").rows() }
    fun fixed(): List<Choice>? {
        if (facility) return null
        if (project && key == "bxxm") return projectCodes.map { (title, code) -> Choice(code, title) }
        if (project) return projects.map { title ->
            val option = options.find { it.display() == title || it.first("text","title") == title }
            Choice(option?.first("value","id","name").orEmpty().ifBlank { title },title)
        }
        if (parent.isNotEmpty() || options.isEmpty() || building || slot) return null
        return options.map { Choice(if (editor == "reference") it.first("id","value") else it.first("value","name","id"),it.display()) }
            .takeIf { list -> list.all { it.value.isNotEmpty() } }
    }
}
internal class Form(val catalog: Catalog, val initial: JSONObject, val node: String, construct: JSONObject,
                    actions: List<JSONObject>, val type: String) {
    val id = initial.getString("id")
    val fields = construct.opt("components").rows().map(::Field)
        .filter { it.key.isNotBlank() && it.editor !in listOf("group","label") }.distinctBy { it.key }
        .sortedBy { when { it.booking -> 0; it.slot -> 1; else -> 2 } }
    init {
        val area = fields.find { it.area && !it.hidden }
        val date = fields.find { it.booking && !it.hidden }
        fields.forEach {
            if (it.building && area != null) {
                it.parent = area.key
                it.parkBuilding = "所在园区" in area.label || catalog != catalogs.first()
            }
            if (it.facility) {
                it.parent = area?.key ?: "bxqy"
                it.projectKey = fields.find { field -> field.project && !field.hidden }?.key ?: "bxxm"
            }
            if (it.slot && date != null) it.parent = date.key
        }
    }
    val rule = construct.opt("rules").rows().firstOrNull()?.first("rule_id").orEmpty()
    val submit = actions.find { it.first("name") == "提交" || it.first("display_name") == "提交" }?.first("id").orEmpty()
    val draft = actions.find { "草稿" in it.first("name") || "草稿" in it.first("display_name") }?.first("id").orEmpty()
    fun dateChange(values: Map<String,Any>): JSONArray {
        val ruleId = if (catalog == catalogs.first()) "30b479a2-b6ec-11eb-9936-bf3733cf87f5" else rule
        require(ruleId.isNotBlank())
        val data = obj()
        fields.forEach { field ->
            val raw = values[field.key] ?: initial.opt(field.key)
            val value = if (raw is JSONObject && raw.has("id")) raw.get("id") else raw
            data.put(field.key,if (value.display().isBlank()) JSONObject.NULL else value)
        }
        data.put("id",id).put("type",type).put("service_catalog",catalog.id)
            .put("apply_user",initial.ref("apply_user")).put("yywxsj",JSONObject.NULL)
            .put("yyrq",requireNotNull(timestamp(values["yyrq"].display())))
        return arr(ruleId,obj("type" to "fieldChange","param" to "yyrq"),obj("data" to data,"params" to obj()))
    }

    fun params(values: Map<String,Any>, saving: Boolean): JSONArray {
        val action = if (saving) draft else submit
        require(action.isNotBlank() && (!saving || action != submit))
        val data = obj().merge(initial)
        fields.forEach { if (!data.has(it.key)) data.put(it.key, if (it.upload) 0 else JSONObject.NULL) }
        values.forEach { (k,v) -> data.put(k,v) }
        data.keys().asSequence().toList().forEach { key ->
            val value = data.opt(key)
            if (value is JSONObject && value.has("id")) data.put(key,value.get("id"))
            else if (fields.any { it.key == key && it.date } || key.contains("date",true) || key == "yyrq") {
                data.put(key, if (value.display().isBlank()) JSONObject.NULL else timestamp(value.display()) ?: value)
            }
        }
        return arr(action,arr(obj("id" to id,"type" to type,"node" to node),data,
            obj("service_catalog" to catalog.id))).apply { if (rule.isNotBlank()) put(arr(rule)) }
    }
}

internal val projectCodes = mapOf(
    "电工类" to "供（用）电设施", "水工类" to "供（用）水设施",
    "泥瓦工类" to "排水设施", "木工类" to "基础设施",
    "学生宿舍功能性服务设施" to "学生宿舍功能性服务设施"
)
internal val projects = projectCodes.keys.toList()

internal fun facilityFilters(project: String, area: String): Map<String,String> {
    if (project.isBlank() || area.isBlank()) return emptyMap()
    return mapOf("bxfl" to (projectCodes[project] ?: project), "qyxx" to area)
}

internal fun validRepairMobile(number: String) = mobilePattern.matches(number)

internal fun areaCode(name: String, id: String) = name.ifBlank { id }

internal fun buildingMatches(area: String, id: String, relations: List<String>, path: String): Boolean {
    val short = area.removeSuffix("园区").removeSuffix("校区").removeSuffix("片区").removeSuffix("区域").removeSuffix("区")
    if (relations.isNotEmpty()) return relations.any { it == id || it == area || it == short }
    return short.isNotBlank() && path.contains(short)
}

internal fun dateValidation(result: JSONObject): String {
    val validation = result.getJSONObject("validate")
    val messages = validation.getJSONArray("form").rows() + validation.opt("fields").rows()
    return messages.map { it.first("message") }.filter { it.isNotBlank() }.distinct().joinToString("\n")
}

internal const val FULL_DAY = "当天无可预约时段，请重新选择预约日期"
internal data class Availability(val message: String,val slots: List<Choice>,val full: Set<String>)

internal fun availability(message: String, dictionary: List<Choice>, excluded: Set<String>): Availability {
    val all = dictionary.distinctBy { it.value }.toMutableList()
    for (code in excluded) {
        if (all.none { it.value == code } && code.matches(Regex("[0-9]{1,2}_[0-9]{1,2}"))) {
            all.add(Choice(code,code.split("_").joinToString("–") { it.padStart(2,'0') + ":00" }))
        }
    }
    val closed = message.contains("无可预约") || message.contains("已满")
    val full = if (closed) all.map { it.value }.toSet() else excluded
    val prompt = when {
        message.isNotBlank() -> message
        dictionary.isEmpty() -> "未获取到预约时段，请重新选择日期"
        all.all { it.value in full } -> FULL_DAY
        else -> ""
    }
    return Availability(prompt,all.sortedBy { it.value.substringBefore('_').toIntOrNull() ?: Int.MAX_VALUE },full)
}

internal fun isBookingWeekend(day: Long) =
    java.time.Instant.ofEpochMilli(day).atZone(zone).dayOfWeek.value >= 6

internal fun bookingWeek(today: LocalDate = LocalDate.now(zone)) =
    (0L..5L).map { today.plusDays(it).atStartOfDay(zone).toInstant().toEpochMilli() }

internal val Availability.bookable get() = message.isBlank() && slots.any { it.value !in full }
internal fun Availability.accepts(code: String) = bookable && slots.any { it.value == code && it.value !in full }

internal val Availability.soldOut get() = message.contains("无可预约") || message.contains("已满")

