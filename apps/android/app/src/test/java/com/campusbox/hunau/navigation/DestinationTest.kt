package com.campusbox.hunau.navigation

import org.junit.Assert.*
import org.junit.Test

class DestinationTest {
    @Test fun preservesOrderAfterResolvingOldAndNewKeys() {
        assertEquals(listOf(Destination.Card, Destination.Timetable), Destination.dock(null))
        assertTrue(Destination.dock("").isEmpty())
        assertEquals(listOf(Destination.Notices, Destination.Timetable, Destination.Homework),
            Destination.dock("考试安排,学习通通知,图书馆预约,课表,课程作业,门禁码"))
        assertEquals(listOf(Destination.Card, Destination.Score, Destination.Survey),
            Destination.dock("unknown,card,门禁码,profile,score,survey,bus"))
    }
}
