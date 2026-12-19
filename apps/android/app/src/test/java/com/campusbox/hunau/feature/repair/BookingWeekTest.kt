package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BookingWeekTest {
    @Test fun sixCampusDays() {
        val week = bookingWeek(LocalDate.of(2026,12,29))
        assertEquals(6,week.size)
        assertEquals("2027-01-03",dateText(week.last().toString(),true))
        assertEquals("2026-12-18",dateText(bookingWeek(LocalDate.of(2026,12,13)).last().toString(),true))
    }
    @Test fun recheckSelectedSlot() {
        val choices = listOf(Choice("8_9","早"),Choice("14_15","下午"))
        val result = availability("",choices,setOf("8_9"))
        assertTrue(result.bookable)
        assertFalse(result.accepts("8_9"))
        assertTrue(result.accepts("14_15"))
        assertFalse(availability(FULL_DAY,choices,emptySet()).bookable)
        assertFalse(availability("",emptyList(),emptySet()).bookable)
    }
}
