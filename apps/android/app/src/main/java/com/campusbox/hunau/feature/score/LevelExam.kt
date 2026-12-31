package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.SessionExpired
import org.jsoup.Jsoup

private val cetName = Regex("""(?:英语[四六46]级|CET-?[46](?!\d))""", RegexOption.IGNORE_CASE)

internal data class LevelExam(
    val name: String,
    val date: String,
    val total: String,
    val grade: String,
    val details: Map<String, String>
) {
    val passed: Boolean? = if (cetName.containsMatchIn(name.replace(" ", "")) ||
        name in listOf("四级", "六级")) {
        total.toBigDecimalOrNull()?.let { it >= 425.toBigDecimal() }
    } else null
}

internal fun parseLevelExams(html: String): List<LevelExam> {
    val table = Jsoup.parse(html).getElementById("dataList") ?: throw SessionExpired()
    val rows = table.select("tr")
    require(rows.size >= 2)
    val header = rows[0].children().map { it.text().substringBefore('(').substringBefore('（').trim() }
    require(header == listOf("序号", "考级课程", "分数类成绩", "等级类成绩", "考级时间"))
    val scores = listOf("笔试", "机试", "总成绩")
    require(rows[1].children().map { it.text() } == scores + scores)
    return rows.drop(2).mapNotNull { row ->
        val cells = row.children().map { it.text().trim() }
        if (cells.isEmpty() || (cells.size == 1 && listOf("暂无", "无数据", "没有").any { it in cells[0] }))
            return@mapNotNull null
        require(cells.size == 9 && cells[1].isNotBlank())
        val name = cells[1].substringBefore('（').substringBefore('(').trim()
        val title = if (cells[1] == "$name（$name）" || cells[1] == "$name($name)") name else cells[1]
        LevelExam(title, cells[8], cells[4], cells[7], linkedMapOf(
            "笔试分数" to cells[2], "机试分数" to cells[3], "总分" to cells[4],
            "笔试等级" to cells[5], "机试等级" to cells[6], "总评等级" to cells[7]
        ).filterValues { it.isNotBlank() })
    }.sortedByDescending { it.date }
}
