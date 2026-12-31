package com.campusbox.hunau.feature.timetable

import com.campusbox.hunau.core.session.CampusException
import com.campusbox.hunau.core.session.SessionExpired
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.*
import java.io.IOException
import java.time.LocalDate

internal suspend fun academicTerm(fetch: (Int) -> JSONObject, progress: (Int) -> Unit): Term = coroutineScope {
    var completed = 0
    suspend fun load(week: Int): JSONObject {
        val block = try {
            withContext(Dispatchers.IO) {
                val json = fetch(week)
                require(json.optString("code") == "1")
                json.getJSONArray("data").getJSONObject(0).also { it.getJSONArray("courses") }
            }
        } catch (expired: SessionExpired) {
            throw expired
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IOException) {
            throw CampusException("第 ${week} 周网络请求失败，请重试")
        } catch (error: Exception) {
            throw CampusException("第 ${week} 周教务数据异常，请重试")
        }
        progress(++completed)
        return block
    }
    val first = load(1)
    val start = runCatching {
        val date = first.getJSONArray("date").getJSONObject(0)
        val day = date.getInt("xqid")
        val week = date.getInt("zc")
        val calendar = LocalDate.parse(date.getString("mxrq"))
        require(calendar.dayOfWeek.value == day && week in 1..20)
        calendar.minusDays(day - 1L).minusWeeks(week - 1L)
    }.getOrElse { throw CampusException("无法确定本学期第一周的日期") }
    val permits = Semaphore(4)
    val blocks = listOf(first) + (2..20).map { week -> async { permits.withPermit { load(week) } } }.awaitAll()
    val occurrences = linkedMapOf<Lesson, MutableSet<Int>>()
    blocks.forEachIndexed { index, block ->
        val courses = block.getJSONArray("courses")
        for (i in 0 until courses.length()) {
            val row = courses.getJSONObject(i)
            val name = row.optString("courseName").trim()
            if (name.isEmpty()) continue
            val encoded = row.optString("classTime").drop(1)
            val periods = if (encoded.matches(Regex("(?:[0-9]{2})+"))) encoded.chunked(2)
                else row.optString("weekNoteDetail").split(',').map { it.trim().takeLast(2) }
            val node = periods.first().toIntOrNull() ?: 0
            val end = maxOf(periods.last().toIntOrNull() ?: 0, node + row.optInt("coursesNote") - 1)
            val rawDay = row.getInt("weekDay")
            val day = if (rawDay == 0) 7 else rawDay
            if (day !in 1..7 || node !in 1..50 || end !in node..50) throw CampusException("第 ${index + 1} 周课程节次异常")
            val lesson = Lesson(name, row.optString("classroomName"), row.optString("teacherName"),
                day, node, end - node + 1, 0, 0, 0)
            occurrences.getOrPut(lesson) { sortedSetOf() }.add(index + 1)
        }
    }
    if (occurrences.isEmpty()) throw CampusException("本学期未查询到课程")
    val lessons = buildList {
        for ((lesson, weeks) in occurrences) {
            var firstWeek = weeks.first()
            var lastWeek = firstWeek
            for (week in weeks.drop(1)) {
                if (week > lastWeek + 1) {
                    add(lesson.copy(first = firstWeek, last = lastWeek))
                    firstWeek = week
                }
                lastWeek = week
            }
            add(lesson.copy(first = firstWeek, last = lastWeek))
        }
    }
    Term("教务课表", start, 20, lessons)
}

internal fun Term.toScheduleText(): String {
    val names = JSONArray()
    val entries = JSONArray()
    lessons.forEachIndexed { id, lesson ->
        names.put(JSONObject().put("id", id).put("courseName", lesson.name))
        entries.put(JSONObject().put("id", id).put("room", lesson.room).put("teacher", lesson.teacher)
            .put("day", lesson.day).put("startNode", lesson.node).put("step", lesson.length)
            .put("startWeek", lesson.first).put("endWeek", lesson.last).put("type", lesson.type))
    }
    val meta = JSONObject().put("tableName", name).put("startDate", start.toString()).put("maxWeek", weeks)
    return listOf("{}", "[]", meta, names, entries).joinToString("\n")
}
