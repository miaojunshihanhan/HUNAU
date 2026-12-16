package com.campusbox.hunau.feature.timetable

import android.content.Context
import java.time.*
import java.time.temporal.ChronoUnit
import org.json.JSONArray

internal data class Period(val start: LocalTime, val end: LocalTime)
internal fun periods(context: Context): Map<Int, Period> {
    val rows = JSONArray(context.assets.open("periods.json").bufferedReader().use { it.readText() })
    return buildMap {
        repeat(rows.length()) {
            val row = rows.getJSONObject(it)
            val period = Period(LocalTime.parse(row.getString("startTime")), LocalTime.parse(row.getString("endTime")))
            if (period.end > period.start) put(row.getInt("node"), period)
        }
    }
}

internal val campusZone = ZoneId.of("Asia/Shanghai")
internal fun Term.week(date: LocalDate) = ChronoUnit.DAYS.between(start, date).toInt().floorDiv(7) + 1
internal fun Term.weekLessons(week: Int) = lessons.filter {
    week in 1..weeks && week in it.first..it.last &&
        (it.type == 0 || it.type == if (week % 2 == 1) 1 else 2)
}.distinct().sortedWith(compareBy({ it.day }, { it.node }, { it.name }))

internal data class CourseOccurrence(val lesson: Lesson, val week: Int, val date: LocalDate,
    val start: Long?, val end: Long?) {
    val key get() = "$date-${lesson.hashCode()}"
    fun remind(minutes: Int) = start?.minus(minutes * 60000L)
}

internal fun Term.occurrences(week: Int, times: Map<Int, Period>) = weekLessons(week).map { lesson ->
    val date = start.plusWeeks(week - 1L).plusDays(lesson.day - 1L)
    val slots = (lesson.node until lesson.node + lesson.length).mapNotNull(times::get)
    val valid = slots.size == lesson.length && slots.zipWithNext().all { (a,b) -> a.end <= b.start }
    fun instant(time: LocalTime) = date.atTime(time).atZone(campusZone).toInstant().toEpochMilli()
    CourseOccurrence(lesson, week, date, if (valid) instant(slots.first().start) else null,
        if (valid) instant(slots.last().end) else null)
}

internal data class CourseColor(val bg: Int, val ink: Int)
internal fun Term.palette(): Map<String, CourseColor> {
    val colors = listOf(0xD5EBDF to 0x205640, 0xF1DCE0 to 0x783D4B, 0xD3E7ED to 0x245568,
        0xF5E3CE to 0x754920, 0xDCE6F4 to 0x344F75, 0xE1E9D3 to 0x435A2E,
        0xF4EBCB to 0x69541D, 0xCFE8E5 to 0x205B56, 0xEEDCD3 to 0x733F32,
        0xD4E2CC to 0x36562A, 0xE6E6CF to 0x575831, 0xDAE3E5 to 0x374F59)
    val byName = lessons.groupBy { it.name }.toSortedMap()
    val assigned = mutableMapOf<String,CourseColor>()
    val swatches = colors.map { (bg,ink) -> CourseColor(bg or 0xff000000.toInt(),ink or 0xff000000.toInt()) }
    val used = mutableMapOf<CourseColor,Int>()
    for ((name,slots) in byName) {
        val adjacent = lessons.mapNotNull { other ->
            val color = assigned[other.name] ?: return@mapNotNull null
            color.takeIf { slots.any { slot ->
                kotlin.math.abs(slot.day-other.day) <= 1 &&
                    slot.node <= other.node+other.length && other.node <= slot.node+slot.length &&
                    slot.first <= other.last && other.first <= slot.last
            } }
        }.toSet()
        val choice = swatches.minWith(compareBy({ it in adjacent }, { used[it] ?: 0 }))
        assigned[name] = choice
        used[choice] = (used[choice] ?: 0)+1
    }
    return assigned
}

// Connected overlaps occupy a single span, with independently clickable stacked cards.
internal fun List<Lesson>.blocks(): List<List<Lesson>> {
    val groups = mutableListOf<MutableList<Lesson>>()
    var end = 0
    for (lesson in this) {
        if (groups.lastOrNull()?.first()?.day != lesson.day || lesson.node >= end) {
            groups.add(mutableListOf())
            end = 0
        }
        groups.last().add(lesson)
        end = maxOf(end, lesson.node + lesson.length)
    }
    return groups
}
