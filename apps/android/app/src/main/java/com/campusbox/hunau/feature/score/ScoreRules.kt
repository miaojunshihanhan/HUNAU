package com.campusbox.hunau.feature.score

// 学期列表按降序排列，缺失学期的课程仍可通过全部学期查看。
internal fun latestTerm(terms: List<Semester>) = terms.firstOrNull { it.id.isNotBlank() && it.id != "学期未知" }?.id.orEmpty()
internal data class Semester(val id: String, val name: String, val current: Boolean)
// 教务学期列表已按时间倒序，当前学期之前的条目是尚未开始的学期。
internal fun mobileTerms(choices: List<Semester>, now: Long): List<Semester> {
    val current = choices.indexOfFirst { it.current }
    if (current >= 0) return choices.drop(current)
    val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.of("Asia/Shanghai"))
    val cutoff = when (today.monthValue) {
        1 -> (today.year - 1) * 10 + 1
        in 2..8 -> (today.year - 1) * 10 + 2
        else -> today.year * 10 + 1
    }
    val format = Regex("""^(\d{4})(?:-\d{4})?-?([12])$""")
    return choices.filter { term ->
        val parts = format.matchEntire(term.id)?.groupValues
        parts == null || parts[1].toInt() * 10 + parts[2].toInt() <= cutoff
    }
}

internal data class Grade(
    val name: String, val score: String, val credit: String?, val code: String?,
    val nature: String?, val attribute: String?, val exam: String?,
    val fields: Map<String, String> = emptyMap(),
    val usual: String? = fields["平时成绩"] ?: fields["平时分"] ?: fields["平时"],
    val finalExam: String? = fields["期末成绩"] ?: fields["期末分"] ?: fields["期末"],
    val points: String? = fields["绩点"] ?: fields["课程绩点"]
) {
    val failed = score in setOf("不及格", "不合格", "未通过") ||
        (score.toDoubleOrNull()?.let { it < 60 } == true)
}

internal fun List<Grade>.totalCredits(): String {
    val credits = map { it.credit?.toBigDecimalOrNull() ?: return "暂无" }
    return credits.sumOf { it }.stripTrailingZeros().toPlainString()
}

internal data class CourseFilter(val query: String = "", val nature: String = "", val exam: String = "") {
    fun matches(grade: Grade): Boolean {
        val key = query.trim()
        return (grade.name.contains(key, true) || grade.code?.contains(key, true) == true) &&
            (nature.isEmpty() || nature == grade.nature) && (exam.isEmpty() || exam == grade.exam)
    }
}

internal fun List<Grade>.courseMetrics(
    term: String?, filter: CourseFilter, totals: Map<String, String>
): List<Pair<String, String>> {
    // 教务系统只提供全量均分，筛选后的统计只能使用当前课程。
    val summary = if (term == "" && filter == CourseFilter()) totals else emptyMap()
    return listOf("课程数量" to (summary["所修门数"] ?: size.toString()),
        "总学分" to (summary["所修总学分"] ?: totalCredits())) +
        listOf("平均学分绩点", "平均成绩").mapNotNull { key -> summary[key]?.let { key to it } }
}
