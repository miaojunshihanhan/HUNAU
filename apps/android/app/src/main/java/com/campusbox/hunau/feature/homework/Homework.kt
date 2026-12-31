package com.campusbox.hunau.feature.homework

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import org.jsoup.Jsoup
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal const val HOUR = 3600000L
private const val base = "https://mooc1-api.chaoxing.com/mooc-ans/work/"
internal enum class Submission(val label: String) { Pending("待提交"), Done("已完成"), Closed("已截止") }
internal data class Homework(val id: String, val course: String, val title: String, val state: Submission,
    val due: Long?, val raw: String, val url: String) {
    fun status(now: Long) = if (state == Submission.Pending && due != null && now >= due) Submission.Closed else state
    fun window(now: Long): Int? {
        if (status(now) != Submission.Pending || due == null) return null
        return when {
            due - now <= 24 * HOUR -> 24
            due - now <= 48 * HOUR -> 48
            else -> null
        }
    }
    fun stabilize(old: Homework?): Homework {
        val previous = old?.due ?: return this
        return if (due != null && kotlin.math.abs(previous - due) < 60000) copy(due = previous) else this
    }
}

internal fun homeworkLink(data: String): String {
    val uri = data.toHttpUrlOrNull() ?: base.toHttpUrlOrNull()!!.resolve(data.takeIf { it.startsWith("/") } ?: return "") ?: return ""
    val task = uri.queryParameter("taskrefId")
    val course = uri.queryParameter("courseId")
    val clazz = uri.queryParameter("clazzId")
    if (task != null && course != null && clazz != null)
        return (base + "phone/task-work").toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("taskrefId",task).addQueryParameter("courseId",course)
            .addQueryParameter("classId",clazz).addQueryParameter("ut","s").build().toString()
    return if (uri.isHttps && uri.host.endsWith(".chaoxing.com")) uri.toString() else ""
}

private val duration = Regex("""(\d+)\s*(天|小时|分钟)""")
internal fun parseHomework(html: String, now: Long): List<Homework> {
    val doc = Jsoup.parse(html)
    val items = doc.select("li[onclick^=goTask]")
    if (items.isEmpty()) {
        if (doc.selectFirst("input[type=password]") != null || doc.text().contains("登录") ||
            html.contains("passport2.chaoxing.com")) throw SessionExpired()
        if (Regex("暂无.{0,8}作业|没有.{0,8}作业|暂无数据").containsMatchIn(doc.text())) return emptyList()
        throw CampusException("无法识别作业列表，请稍后重试")
    }
    return items.mapNotNull { li ->
        val box = li.selectFirst("div[role=option]") ?: return@mapNotNull null
        val title = box.selectFirst("p")?.text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val spans = box.select("span").eachText()
        val course = spans.firstOrNull { it.startsWith("《") && it.endsWith("》") }.orEmpty()
        val raw = spans.firstOrNull { it.contains("剩余") && duration.containsMatchIn(it.substringAfter("剩余")) }
            ?: spans.firstOrNull { it.contains("剩余") || duration.containsMatchIn(it) }.orEmpty()
        val status = box.selectFirst("span.status")?.text() ?: spans.firstOrNull { it != course && it != raw }.orEmpty()
        val state = when {
            status in listOf("已截止","已过期") -> Submission.Closed
            status.isBlank() -> return@mapNotNull null
            status != "未提交" -> Submission.Done
            li.selectFirst(".spanImg img")?.attr("src").orEmpty().contains("task-work-gray.png") -> Submission.Closed
            else -> Submission.Pending
        }
        val countdown = raw.substringAfter("剩余").trimStart(' ', '：', ':')
        val minutes = duration.findAll(countdown).distinctBy { it.groupValues[2] }.sumOf {
            (it.groupValues[1].toIntOrNull() ?: 0).toLong() * when (it.groupValues[2]) {
                "天" -> 1440
                "小时" -> 60
                else -> 1
            }
        }
        val due = minutes.takeIf { it in 1..5256000L }?.let { now + it * 60000 }
        val data = li.attr("data")
        val url = homeworkLink(data)
        val key = url.ifBlank { data.ifBlank { "$course|$title" } }
        Homework(java.util.UUID.nameUUIDFromBytes(key.toByteArray()).toString(),course,title,state,due,raw,url)
    }.distinctBy { it.id }.ifEmpty { throw CampusException("作业数据不完整") }
}

internal fun fetchHomework(session: CampusSession): List<Homework> {
    val client = appHttpClientBuilder(session).cookieJar(session).followRedirects(false).callTimeout(7,TimeUnit.SECONDS).build()
    return client.newCall(Request.Builder().url(base + "stu-work").build()).execute().use {
        if (it.code == 401 || it.isRedirect) throw SessionExpired()
        if (!it.isSuccessful) throw ServiceHttpError(it.code)
        parseHomework(it.body?.string().orEmpty(),System.currentTimeMillis())
    }
}
