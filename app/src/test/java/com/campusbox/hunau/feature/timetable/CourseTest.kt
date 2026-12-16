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
