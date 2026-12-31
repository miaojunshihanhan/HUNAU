package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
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

// 与成绩 Model 同寿命，仅保存本次登录的数据。电脑端成功后替换所有移动端缓存。
internal class ScoreRepository(
    private val mobile: ScoreApi,
    private val desktop: (() -> Transcript)?,
    private val quickDesktop: (() -> Transcript)? = desktop
) {
    private val cache = mutableMapOf<String, List<Grade>>()
    val supportsDesktop get() = desktop != null
    fun courses(quick: Boolean) = requireNotNull(if (quick) quickDesktop else desktop).invoke()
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

internal data class DesktopRetry(val delayMillis: Long, val quick: Boolean)

// 移动端成功才快速补查。
internal fun desktopRetry(failures: Int, mobileReady: Boolean): DesktopRetry {
    val quickDelays = listOf(300L, 500L, 800L)
    if (mobileReady && failures < quickDelays.size) return DesktopRetry(quickDelays[failures], true)
    val exponent = if (mobileReady) failures - quickDelays.size + 1 else failures
    return DesktopRetry(1000L shl exponent.coerceAtMost(5), false)
}
