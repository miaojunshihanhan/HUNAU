package com.campusbox.hunau.feature.timetable


import org.json.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal data class Lesson(val name: String, val room: String, val teacher: String, val day: Int,
    val node: Int, val length: Int, val first: Int, val last: Int, val type: Int)

internal data class Term(val name: String, val start: LocalDate, val weeks: Int, val lessons: List<Lesson>)

/**
 * @brief 解析 WakeUp 导出的学期课表
 * @param source 导出的课表文本
 * @return 包含学期信息和课程安排的课表
 */
internal fun parseTerm(source: String): Term {
    val lines = source.trim().removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
    val meta = JSONObject(lines[2])
    val names = JSONArray(lines[3])
    val titles = (0 until names.length()).associate {
        val item = names.getJSONObject(it)
        item.getInt("id") to item.getString("courseName")
    }
    val entries = JSONArray(lines[4])
    val weeks = meta.getInt("maxWeek")
    require(weeks in 1..100)
    val lessons = (0 until entries.length()).map {
        val row = entries.getJSONObject(it)
        val lesson = Lesson(titles.getValue(row.getInt("id")), row.optString("room"), row.optString("teacher"),
            row.getInt("day"), row.getInt("startNode"), row.getInt("step"), row.getInt("startWeek"),
            row.getInt("endWeek"), row.optInt("type"))
        require(lesson.day in 1..7 && lesson.node in 1..50 && lesson.length in 1..(51-lesson.node))
        lesson
    }
    return Term(meta.getString("tableName"), LocalDate.parse(meta.getString("startDate"),
        DateTimeFormatter.ofPattern("uuuu-M-d")), weeks, lessons)
}
