package com.campusbox.hunau.feature.notice

import com.campusbox.hunau.app.*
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

internal data class Resource(val name: String, val url: String, val image: Boolean)
internal data class Notice(
    val uuid: String, val id: String, val title: String, val body: String,
    val sender: String, val time: String, val read: Boolean,
    val resources: List<Resource> = emptyList()
)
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
    fun link(name: String, value: String, image: Boolean = false) {
        val url = value.toHttpUrlOrNull() ?: return
        links[url.toString()] = Resource(name.ifBlank { url.pathSegments.last().ifBlank { url.host } },
            url.toString(), image || url.encodedPath.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png","webp","gif"))
    }
    var title = ""
    fun attachments(value: Any?, depth: Int = 0) {
        if (depth > 8) return
        when (value) {
            is String -> if (value.trimStart().firstOrNull() in listOf('[','{')) {
                runCatching { JSONTokener(value).nextValue() }.getOrNull()?.let { attachments(it, depth + 1) }
            }
            is JSONArray -> for (i in 0 until value.length()) attachments(value.opt(i), depth + 1)
            is JSONObject -> {
                if (title.isEmpty()) title = value.field("title")
                link(value.field("fileName","name","title"), value.field("downloadUrl","fileUrl","url","src"))
                link("图片", value.field("imageUrl","imgUrl","originalUrl"), true)
                value.keys().forEach { attachments(value.opt(it), depth + 1) }
            }
        }
    }
    attachments(data.opt("attachment"))
    val heading = title.ifBlank { data.field("title") }
    listOf("attachments","files","images").forEach { attachments(data.opt(it)) }
    val raw = data.field("content","noticeContent")
    val doc = Jsoup.parseBodyFragment(raw.replace("\n", "<br>"), base)
    doc.select("script,style").remove()
    doc.select("img[src]").forEach { link(it.attr("alt").ifBlank { "图片" }, it.absUrl("src"), true) }
    doc.select("a[href]").forEach { link(it.text(), it.absUrl("href")) }
    doc.select("ol").forEach { list ->
        var number = list.attr("start").toIntOrNull() ?: 1
        list.children().filter { it.tagName() == "li" }.forEach { it.prependText("${number++}. ") }
    }
    doc.select("p,div,li,tr,h1,h2,h3,h4,blockquote").forEach { it.before("<br>").after("<br>") }
    val body = doc.body().wholeText().replace('\u00a0',' ').replace(Regex("""\n\s*\n"""), "\n\n").trim()
        .ifBlank { fallback?.body.orEmpty() }
    Regex("""https?://[^\s<>"，。；、）]+""").findAll(body).forEach { link("", it.value) }
    val time = data.field("insertTime").toLongOrNull()?.takeIf { it > 0 }?.let { date.format(Instant.ofEpochMilli(it)) }
    return Notice(
        fallback?.uuid ?: data.field("uuid"), data.field("idCode").ifBlank { fallback?.id.orEmpty() },
        heading.ifBlank { fallback?.title ?: body.lineSequence().first().take(100).ifBlank { "学习通知" } },
        body, data.field("createrName","sender").ifBlank { fallback?.sender.orEmpty() },
        time ?: fallback?.time.orEmpty(), fallback?.read ?: (data.field("isread") == "1"),
        (links.values + fallback?.resources.orEmpty()).distinctBy { it.url }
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
            if (!response.isSuccessful) throw com.campusbox.hunau.app.ServiceHttpError(response.code)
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
