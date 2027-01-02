package com.campusbox.hunau.feature.timetable

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class CourseTest {
    private val monday = LocalDate.of(2026,9,7)
    private val lesson = Lesson("信号与系统","十三教108","李老师",1,1,2,1,20,0)
    private val term = Term("秋",monday,20,listOf(lesson))
    private val times = mapOf(1 to Period(LocalTime.of(8,0),LocalTime.of(8,45)),
        2 to Period(LocalTime.of(8,55),LocalTime.of(9,40)))

    @Test fun detailStopMatchesSingleSelectionAndPreservesOtherSessions() {
        for ((type, week) in listOf(0 to 3, 1 to 3, 2 to 4)) {
            val plan = term.copy(lessons=listOf(lesson.copy(type=type), lesson.copy(node=5)))
            val before = plan.adjustable(emptyList())
            val selected = before.single { it.first == week && it.node == 1 }
            val detail = plan.occurrences(week,times).single { it.lesson.node == 1 }
            val stop = detail.lesson.inWeek(detail.week).stopChange()
            assertEquals(Change(listOf(selected),null,null,""), stop)
            assertEquals(before - selected, plan.adjustable(listOf(stop)))
        }
    }

    @Test fun adjustmentConflictUndoAndReimport() {
        val row = term.instances().first()
        val change = Change(listOf(row),monday.plusWeeks(1),1,"新教室")
        val adjusted = term.adjust(listOf(change))
        assertTrue(change in adjusted.conflicts)
        assertTrue(adjusted.term.weekLessons(1).isEmpty())
        assertEquals(2,adjusted.term.occurrences(2,times).size)
        assertTrue(change in term.copy(lessons=emptyList()).adjust(listOf(change)).pending)
        assertEquals(term,term.adjust(emptyList()).term)
        val stop = Change(listOf(row.copy(first=2,last=2)),null,null,"")
        val holiday = stop.copy(from=monday.plusWeeks(1),until=monday.plusWeeks(1))
        assertTrue(term.adjust(listOf(holiday,change)).term.weekLessons(2).isEmpty())
        val result = term.adjust(listOf(stop,change))
        assertTrue(result.conflicts.isEmpty())
        assertEquals("新教室",result.term.weekLessons(2).single().room)
    }

    @Test fun namesAreUniqueButSessionsRemainSelectable() {
        val late = lesson.copy(name=" "+lesson.name, node=5,room="B")
        val grouped = term.copy(weeks=2,lessons=listOf(lesson,late)).instances().byCourseName()
        assertEquals(listOf(lesson.name),grouped.keys.toList())
        assertEquals(listOf(1,5),grouped.getValue(lesson.name).filter { it.first==2 }.map { it.node })
    }

    @Test fun onlyAvailableWeeksCanBeSelected() {
        val odd = term.copy(weeks=6,lessons=listOf(lesson.copy(type=1)))
        val rows = odd.adjustable(emptyList())
        assertEquals(listOf(1,3,5),rows.map { it.first })
        val move = Change(listOf(rows.first()),monday.plusDays(4),null,"")
        val stop = Change(listOf(rows.last()),null,null,"")
        assertEquals(listOf(1,3),odd.adjustable(listOf(move,stop)).map { it.first })
        val moved = odd.destination(rows.first(),move)
        assertEquals(lesson.room,moved.room)
        assertEquals(lesson.node,moved.node)
    }

    @Test fun rescheduleThenMoveDayStopAndUndo() {
        val single = term.copy(lessons=listOf(lesson.copy(last=1)))
        val first = Change(single.instances(),monday.plusDays(8),5,"B")
        val current = single.adjustable(listOf(first)).single()
        assertEquals(single.destination(single.instances().single(),first),current)
        val day = Change(listOf(current),monday.plusDays(16),null,"")
        val next = single.adjustable(listOf(first,day)).single()
        assertEquals(current.copy(first=3,last=3,day=3),next)
        val detail = single.adjust(listOf(first,day)).term.occurrences(3,times).single()
        val stop = detail.lesson.inWeek(detail.week).stopChange()
        assertEquals(Change(listOf(next),null,null,""), stop)
        assertTrue(single.adjustable(listOf(first,day,stop)).isEmpty())
        assertEquals(listOf(next),single.adjustable(listOf(first,day)))
        assertTrue(day in single.adjust(listOf(day)).pending)
    }

    @Test fun consecutivePeriodsHaveOneReminderAndOneEnd() {
        val row = term.copy(lessons=listOf(lesson,lesson)).occurrences(1,times).single()
        assertEquals(Instant.parse("2026-09-06T23:40:00Z").toEpochMilli(),row.remind(20))
        assertEquals(Instant.parse("2026-09-07T01:40:00Z").toEpochMilli(),row.end)
        assertNull(term.occurrences(1,times.minus(2)).single().start)
        assertNull(term.occurrences(1,times + (2 to times.getValue(1))).single().end)
    }

    @Test fun semesterBoundariesAndWeekParity() {
        val alternating = term.copy(lessons=listOf(lesson.copy(type=1),lesson.copy(name="双",type=2,day=7)))
        assertEquals(0,term.week(monday.minusDays(1)))
        assertTrue(term.weekLessons(0).isEmpty())
        assertTrue(term.weekLessons(21).isEmpty())
        assertEquals(lesson.name,alternating.weekLessons(1).single().name)
        assertEquals(monday.plusDays(13),alternating.occurrences(2,times).single().date)
        assertEquals(3,term.week(monday.plusDays(14)))
    }

    @Test fun adjacentAndOverlappingClassesStayDistinct() {
        val all = listOf(lesson,lesson.copy(name="实验",node=2),lesson.copy(node=4),lesson.copy(day=2))
        val mixed = term.copy(lessons=all)
        assertEquals(listOf(2,1,1),mixed.weekLessons(3).blocks().map { it.size })
        assertEquals(mixed.palette(),mixed.copy(lessons=all.reversed()).palette())
        assertEquals(2,mixed.palette().values.distinct().size)
    }
}
