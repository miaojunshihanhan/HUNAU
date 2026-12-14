package com.campusbox.hunau.feature.score

import org.junit.Assert.*
import org.junit.Test

class LevelExamTest {
    private fun table(vararg records: String) = """
        <table id="dataList">
        <tr><th rowspan="2">序号</th><th rowspan="2">考级课程(等级)</th>
        <th colspan="3">分数类成绩</th><th colspan="3">等级类成绩</th><th rowspan="2">考级时间</th></tr>
        <tr><th>笔试</th><th>机试</th><th>总成绩</th><th>笔试</th><th>机试</th><th>总成绩</th></tr>
        ${records.joinToString("")}
        </table>
    """

    private fun row(name: String, score: String, date: String = "") =
        "<tr><td>1</td><td>$name（$name）</td><td>0</td><td>0</td><td>$score</td>" +
            "<td></td><td></td><td>良好</td><td>$date</td></tr>"

    @Test fun separateAttemptsAndUseNumericTotal() {
        val results = parseLevelExams(table(
            row("大学英语六级", "424", "2025-06-01"), row("大学英语六级", "425", "2025-12-01"),
            row("大学英语四级", "425.0"), row("大学英语四级", "424.9")
        ))
        assertEquals(listOf(true, false, true, false), results.map { it.passed })
        assertEquals("大学英语六级", results.first().name)
        assertEquals("良好", results.first().grade)
        assertEquals("425", results.first().details["总分"])
    }

    @Test fun noBadgeForUnknownOrOtherExams() {
        val results = parseLevelExams(table(row("大学英语四级", ""), row("CET-6", "缺考"),
            row("计算机四级", "83")))
        assertEquals(3, results.size)
        assertTrue(results.all { it.passed == null })
        assertTrue(parseLevelExams(table()).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectUnexpectedColumns() {
        parseLevelExams(table("<tr><td>1</td><td>大学英语四级</td></tr>"))
    }
}
