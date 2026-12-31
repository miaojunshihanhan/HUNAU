package com.campusbox.hunau.feature.notice

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class Resource(val name: String, val url: String, val image: Boolean,
    val homework: Boolean = false, val file: Boolean = false, val extension: String = "")
internal data class Notice(
    val uuid: String, val id: String, val title: String, val body: String,
    val sender: String, val time: String, val read: Boolean,
    val resources: List<Resource> = emptyList(),
    val html: String = ""
) {
    val survey get() = sender.trim() == "学工系统" && "问卷" in title
    fun opensSurvey(item: Resource): Boolean {
        if (!survey || item.file || item.image || item.homework) return false
        val url = item.url.toHttpUrlOrNull() ?: return false
        return "问卷" in item.name || url.encodedPath.contains("/wjdc/", true) ||
            (url.host == "xgxt.hunau.edu.cn" && resources.count { !it.file && !it.image && !it.homework } == 1)
    }

    val studyLink: String? get() = id.takeIf { it.isNotBlank() }?.let {
        "$base/mobile/notice/detail?noticeId=" + encode(it)
    }
}

internal val documentTypes = setOf("pdf","doc","docx","xls","xlsx","ppt","pptx","txt","csv","rtf","zip","wps","et")
internal fun homeworkLink(name: String, url: String) =
    "作业" in name || Regex("""(?i)(?:/|[?&=])(?:work|homework|assignment)(?:id|detail|list|url|/|[?&=.]|$)""").containsMatchIn(url)

internal data class NoticePage(val rows: List<Notice>, val next: String)

internal interface Notices {
    fun list(year: Int, cursor: String): NoticePage
    fun detail(row: Notice): Notice
    fun mark(id: String)
}

private const val base = "https://notice.chaoxing.com"
private val date = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private fun JSONObject.field(vararg keys: String) = keys.firstNotNullOfOrNull {
    if (isNull(it)) null else optString(it).trim().takeIf(String::isNotEmpty)
}.orEmpty()

private fun invalid(): Nothing = throw CampusException("通知数据格式异常，请稍后重试")

internal fun parseNotice(data: JSONObject, fallback: Notice? = null): Notice {
    val links = linkedMapOf<String, Resource>()
    fun link(name: String, value: String, image: Boolean = false, work: Boolean = false, file: Boolean = false, objectId: String = "") {
        val url = (if (value.startsWith("/")) base.toHttpUrlOrNull()?.resolve(value) else value.toHttpUrlOrNull())
        if (url == null && !work && objectId.isBlank()) return
        val target = if (url != null && !url.isHttps && url.host.endsWith(".chaoxing.com"))
            url.newBuilder().scheme("https").build().toString() else url?.toString() ?: objectId
        val label = name.ifBlank { url?.pathSegments?.last().orEmpty().ifBlank { url?.host ?: "课程作业" } }
        val ext = listOf(label, url?.pathSegments?.last().orEmpty()).map { it.substringAfterLast('.', "").lowercase() }
            .firstOrNull { it in documentTypes || it in setOf("jpg","jpeg","png","webp","gif") }.orEmpty()
        val photo = image || ext.isNotEmpty() && ext !in documentTypes
        val document = !photo && (file || ext in documentTypes)
        val homework = !photo && ext !in documentTypes && (work || homeworkLink(label, target) && !document)
        if (target.isNotEmpty() && links.values.any { it.url == target }) return
        val key = if (homework) "homework" else target
        links.putIfAbsent(key, Resource(label, target, photo, homework, document, ext))
    }
    var title = ""
    // 详情的 content 可能只是摘要，富文本另存于附件或经过实体转义。
    val styled = Regex("""(?i)<(?:p|br|strong|b|u|font|span|mark|div|h[1-6]|li|a|img)\b""")
    var rich = ""
    fun collectBody(source: JSONObject) {
        if (rich.contains("style", true)) return
        for (key in listOf("rtf_content","rtfContent","htmlContent","contentHtml","richContent","richText","html","content","noticeContent")) {
            var value = (source.opt(key) as? String)?.trim().orEmpty()
            if (value.contains("&lt;", true)) value = org.jsoup.parser.Parser.unescapeEntities(value, false)
            if (!styled.containsMatchIn(value)) continue
            if (value.contains("style", true)) {
                rich = value
                return
            }
            if (rich.isEmpty()) rich = value
        }
    }
    collectBody(data)
    fun attachments(value: Any?, depth: Int = 0) {
        if (depth > 8) return
        when (value) {
            is String -> if (value.trimStart().firstOrNull() in listOf('[','{')) {
                runCatching { JSONTokener(value).nextValue() }.getOrNull()?.let { attachments(it, depth + 1) }
            }
            is JSONArray -> for (i in 0 until value.length()) attachments(value.opt(i), depth + 1)
            is JSONObject -> {
                collectBody(value)
                if (title.isEmpty()) title = value.field("title")
                val name = value.field("fileName","filename","name","title","workName")
                val direct = value.field("downloadUrl","downloadURL","downloadurl","download_url","fileUrl","fileurl")
                val objectId = value.field("objectId","objectid","objectID")
                val work = value.field("workId","workid","homeworkId","workUrl").isNotEmpty()
                // 只有对象 ID 的附件也保留条目，点击时统一打开原通知。
                val cloud = objectId.isNotBlank() && name.contains('.')
                val address = value.field("url","src","workUrl","link","href").ifBlank { direct }
                link(name, address, work = work, file = direct.isNotBlank() || cloud,
                    objectId = if (cloud) objectId else "")
                link("图片", value.field("imageUrl","imgUrl","originalUrl"), true)
                value.keys().forEach {
                    if (it.lowercase() in setOf("attwork","atthomework","attcoursework") && !value.isNull(it)) {
                        link("课程作业", "", work = true)
                    }
                    attachments(value.opt(it), depth + 1)
                }
            }
        }
    }
    attachments(data.opt("attachment"))
    val heading = data.field("title").ifBlank { title }
    listOf("attachments","files","images","attachmentList","attachList").forEach { attachments(data.opt(it)) }
    val raw = rich.ifBlank { data.field("htmlContent","content","noticeContent","rtf_content","rtfContent") }
    val doc = Jsoup.parseBodyFragment(raw.replace("\n", "<br>"), base)
    doc.select("script,style").remove()
    doc.select("img[src]").forEach { link(it.attr("alt").ifBlank { "图片" }, it.absUrl("src"), true) }
    doc.select("a[href]").forEach { link(it.text(), it.absUrl("href")) }
    doc.select("ol").forEach { list ->
        var number = list.attr("start").toIntOrNull() ?: 1
        list.children().filter { it.tagName() == "li" }.forEach { it.prependText("${number++}. ") }
    }
    doc.select("ul > li").forEach { it.prependText("• ") }
    val html = noticeHtml(doc.body())
    doc.select("p,div,li,tr,h1,h2,h3,h4,blockquote").forEach { it.before("<br>").after("<br>") }
    val body = doc.body().wholeText().replace('\u00a0',' ').replace(Regex("""\n\s*\n"""), "\n\n").trim()
        .ifBlank { fallback?.body.orEmpty() }
    Regex("""(?:\[([^\]]+)]\()?(https?://[^\s<>"，。；、）)]+)""").findAll(body).forEach {
        link(it.groupValues[1], it.groupValues[2])
    }
    val time = data.field("insertTime").toLongOrNull()?.takeIf { it > 0 }?.let { date.format(Instant.ofEpochMilli(it)) }
    return Notice(
        fallback?.uuid ?: data.field("uuid"), data.field("idCode").ifBlank { fallback?.id.orEmpty() },
        heading.ifBlank { fallback?.title ?: body.lineSequence().first().take(100).ifBlank { "学习通知" } },
        body, data.field("createrName","sender").ifBlank { fallback?.sender.orEmpty() },
        time ?: fallback?.time.orEmpty(), fallback?.read ?: (data.field("isread") == "1"),
        (links.values + fallback?.resources.orEmpty()).distinctBy { if (it.homework) "homework" else it.url },
        if (fallback != null && fallback.body == body && rich.isEmpty() && fallback.html.isNotBlank()) fallback.html else html
    )
}

internal fun parsePage(json: JSONObject): NoticePage {
    if (json.field("errorMsg").isNotEmpty()) throw CampusException("通知列表加载失败")
    val notices = json.optJSONObject("notices") ?: invalid()
    val rows = notices.optJSONArray("list") ?: return NoticePage(emptyList(), "")
    val result = List(rows.length()) { parseNotice(rows.optJSONObject(it) ?: invalid()) }
    if (result.any { it.uuid.isBlank() }) invalid()
    return NoticePage(result, if (result.isEmpty()) "" else notices.field("lastGetId"))
}

internal class NoticeApi(session: CampusSession) : Notices {
    private val client = appHttpClientBuilder(session).cookieJar(session).followRedirects(false).build()

    private fun request(builder: Request.Builder): String =
        client.newCall(builder.build()).execute().use { response ->
            val location = response.header("Location").orEmpty()
            if (response.code == 401 || location.contains("passport") || location.contains("/login")) throw SessionExpired()
            if (!response.isSuccessful) throw com.campusbox.hunau.core.network.ServiceHttpError(response.code)
            val text = response.body?.string().orEmpty().trim()
            if (text.startsWith("<") && (text.contains("passport2.chaoxing.com") ||
                    text.contains("/login") || text.contains("登录"))) throw SessionExpired()
            if (text.startsWith("<")) invalid()
            text
        }

    override fun list(year: Int, cursor: String): NoticePage {
        val form = FormBody.Builder().add("type","2").add("year", year.toString())
            .add("lastValue",cursor).add("queryFolderNoticePrevYear","0")
        for (key in listOf("notice_type","sort","folderUUID","kw","startTime","endTime","gKw","gName",
            "tag","fidsCode","filterSenderPuids","filterTags")) form.add(key,"")
        return parsePage(JSONObject(request(Request.Builder().url("$base/pc/notice/getNoticeList")
            .header("Referer","$base/pc/notice/myNotice").header("X-Requested-With","XMLHttpRequest")
            .post(form.build()))))
    }

    override fun detail(row: Notice): Notice {
        val url = "$base/pc/notice".toHttpUrlOrNull()!!.newBuilder().addPathSegment(row.uuid)
            .addPathSegment("getNoticeDetail").addQueryParameter("sendTag","0").build()
        val json = JSONObject(request(Request.Builder().url(url)))
        if (!json.optBoolean("status")) throw CampusException("通知详情加载失败")
        return parseNotice(json.optJSONObject("msg") ?: invalid(), row)
    }

    override fun mark(id: String) {
        if (id.isBlank()) invalid()
        val result = request(Request.Builder().url("$base/mobile/notice/setNoticeRead?noticeId=${encode(id)}"))
        if (result == "false" || result == "0") invalid()
        if (result.startsWith("{")) {
            val json = JSONObject(result)
            if (json.field("status","success","result") in setOf("false","0") || json.field("errorMsg").isNotBlank()) invalid()
        }
    }
}
