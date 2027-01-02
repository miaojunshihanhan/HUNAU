package com.campusbox.hunau.feature.timetable

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

// 每条规则保存操作当时的课次快照，按顺序重放后可逐步撤销。
internal data class Change(val rows: List<Lesson>, val target: LocalDate?, val node: Int?, val room: String,
    val from: LocalDate? = null, val until: LocalDate? = null) {
    fun encode() = JSONObject().put("target", target?.toString()).put("node", node).put("room", room)
        .put("from",from?.toString()).put("until",until?.toString())
        .put("rows", JSONArray(rows.map { JSONArray(listOf(it.name,it.room,it.teacher,it.day,it.node,it.length,it.first)) }))

    companion object {
        fun decode(raw: String): List<Change> {
            val array = JSONArray(raw)
            return List(array.length()) { i ->
                val obj = array.getJSONObject(i)
                val rows = obj.getJSONArray("rows")
                Change(List(rows.length()) { j ->
                    val a = rows.getJSONArray(j)
                    val week = a.getInt(6)
                    Lesson(a.getString(0),a.getString(1),a.getString(2),a.getInt(3),a.getInt(4),a.getInt(5),week,week,0)
                }, obj.optString("target").takeIf { it.isNotBlank() }?.let(LocalDate::parse),
                    obj.optInt("node").takeIf { it > 0 },obj.getString("room"),
                    obj.optString("from").takeIf(String::isNotBlank)?.let(LocalDate::parse),
                    obj.optString("until").takeIf(String::isNotBlank)?.let(LocalDate::parse))
            }
        }
    }
}

internal fun Term.dateOf(row: Lesson) = start.plusWeeks(row.first-1L).plusDays(row.day-1L)
// 单次调整按实际周次匹配，不能保留原课程的周次范围或单双周限制。
internal fun Lesson.inWeek(week: Int) = copy(first=week, last=week, type=0)
internal fun Term.instances() = (1..weeks).flatMap { w -> weekLessons(w).map { it.inWeek(w) } }.distinct()
internal fun Lesson.stopChange() = Change(listOf(this), null, null, "")

internal fun Term.destination(row: Lesson, change: Change): Lesson {
    val date = requireNotNull(change.target)
    val w = week(date)
    return row.copy(day=(date.toEpochDay()-start.toEpochDay()).toInt()%7+1,first=w,last=w,
        node=change.node ?: row.node,room=change.room.ifBlank { row.room })
}

internal fun Lesson.overlaps(other: Lesson) = day == other.day && first == other.first &&
    node < other.node + other.length && other.node < node + length

internal data class Adjusted(val term: Term, val pending: Set<Change>, val conflicts: Set<Change>)

internal fun Term.adjust(rules: List<Change>): Adjusted {
    if (rules.isEmpty()) return Adjusted(this, emptySet(), emptySet())
    val source = instances().toSet()
    val pending = mutableSetOf<Change>()
    val claimed = mutableSetOf<Lesson>()
    val moved = mutableMapOf<Lesson, Pair<Lesson, Change>>()
    // 日期范围按调课后的实际日期计算，避免调入假期的课程继续发出提醒。
    for (rule in rules.sortedBy { it.target == null }) {
        if (rule.from != null && rule.until != null) {
            val range = rule.from..rule.until
            val removed = (source - claimed).filter { dateOf(it) in range }
            val incoming = moved.filterValues { dateOf(it.first) in range }.keys
            if (removed.isEmpty() && incoming.isEmpty()) pending += rule
            claimed += removed
            moved.keys.removeAll(incoming)
            continue
        }
        // 先匹配全部当前课次，再统一替换，避免整天调课只生效一部分。
        val origins = rule.rows.mapNotNull { row ->
            if (row in source && row !in claimed) row
            else moved.entries.firstOrNull { it.value.first == row }?.key
        }
        if (rule.rows.isEmpty() || origins.distinct().size != rule.rows.size ||
            (rule.target != null && week(rule.target) !in 1..weeks)) {
            pending += rule
            continue
        }
        claimed += origins
        rule.rows.forEachIndexed { index, row ->
            val origin = origins[index]
            if (rule.target == null) moved.remove(origin)
            else moved[origin] = destination(row,rule) to rule
        }
    }
    val retained = source - claimed
    val conflicts = moved.mapNotNull { (from, pair) ->
        val (to, rule) = pair
        rule.takeIf { retained.any(to::overlaps) || moved.any { it.key != from && to.overlaps(it.value.first) } }
    }.toSet()
    // 未受影响的课程保留原始周次和单双周信息。
    val result = lessons.flatMap { row ->
        val singles = (maxOf(1,row.first)..minOf(weeks,row.last)).filter {
            row.type == 0 || row.type == (if (it%2 == 1) 1 else 2)
        }.map { row.copy(first=it,last=it,type=0) }
        if (singles.none { it in claimed }) listOf(row) else singles.filterNot { it in claimed }
    } + moved.values.map { it.first }
    return Adjusted(copy(lessons=result.distinct()),pending,conflicts)
}

internal fun Term.adjustable(rules: List<Change>): List<Lesson> = adjust(rules).term.instances()

// 名称只用于第一层选择，保留每个实际课次供周次和时段联动。
internal fun List<Lesson>.byCourseName() = groupBy { it.name.trim() }
