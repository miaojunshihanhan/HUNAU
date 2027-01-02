package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class CourseIndex(val terms: List<Semester>, val rows: Map<String, List<Grade>>)

internal fun Transcript.indexByTerm(): CourseIndex {
    val groups = rows.groupBy { it.fields["开课学期"]?.takeIf(String::isNotBlank) ?: "学期未知" }
    val terms = listOf(Semester("", "全部学期", false)) +
        groups.keys.sortedDescending().map { Semester(it, it, false) }
    return CourseIndex(terms, groups + ("" to rows))
}

// 仅持久化电脑端原始字段，按学期的索引在恢复时重建。
internal data class SavedScores(val result: Transcript, val stamp: Long) {
    fun encode(): String = JSONObject()
        .put("stamp", stamp)
        .put("summary", JSONObject(result.summary))
        .put("rows", JSONArray().apply { result.rows.forEach { put(JSONObject(it.fields)) } })
        .toString()

    companion object {
        fun decode(raw: String?): SavedScores? = raw?.let {
            runCatching {
                fun JSONObject.strings() = keys().asSequence().associateWith { getString(it) }
                val root = JSONObject(it)
                val data = root.getJSONArray("rows")
                val rows = List(data.length()) { index ->
                    desktopGrade(data.getJSONObject(index).strings())
                }
                val stamp = root.getLong("stamp")
                require(stamp > 0)
                SavedScores(Transcript(rows, root.getJSONObject("summary").strings()), stamp)
            }.getOrNull()
        }
    }
}

internal fun desktopGrade(fields: Map<String, String>) =
    Grade(fields.getValue("课程名称"), fields["成绩"] ?: "暂无", fields["学分"], fields["课程编号"],
        fields["课程性质"], fields["课程属性"], fields["考试性质"], fields)


internal class ScoreRepository(
    private val mobile: ScoreApi,
    private val desktop: (suspend () -> Transcript)?
) {
    private val cache = mutableMapOf<String, List<Grade>>()
    val supportsDesktop get() = desktop != null
    suspend fun courses() = requireNotNull(desktop).invoke()
    fun semesters() = mobile.semesters()
    fun grades(id: String) = mobile.grades(id)
    fun cached(id: String) = cache[id]
    fun save(id: String, rows: List<Grade>) { cache[id] = rows }
    fun accept(result: Transcript): List<Semester> {
        val index = result.indexByTerm()
        cache.clear()
        cache.putAll(index.rows)
        return index.terms
    }

    fun allowsRecovery(error: Exception) = error !is LoginProblem &&
            !(error is ServiceHttpError && error.status in 400..499 && error.status != 408)

    fun allowFallback(hasDesktop: Boolean, automatic: Boolean, hasRows: Boolean) =
        !hasDesktop && !(automatic && hasRows)

    fun source(time: Long, mobileAvailable: Boolean): String? {
        if (time == 0L) return if (mobileAvailable) "移动端教务" else null
        val stamp = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        return "电脑端教务 · 更新于 " + stamp.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }
}
