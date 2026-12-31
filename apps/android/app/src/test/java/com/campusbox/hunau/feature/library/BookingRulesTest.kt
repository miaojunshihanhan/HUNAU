package com.campusbox.hunau.feature.library

import org.junit.Assert.*
import org.junit.Test

class BookingRulesTest {
    @Test fun refreshOnlyAcceptsUniqueAvailableOriginalSeat() {
        val seat = Cell(1, 1, "01")
        fun available(vararg cells: Cell) = Layout(cells.toList(), 3, 3).availableMatch("01")
        assertTrue(available(seat))
        assertFalse(available())
        assertFalse(available(seat.copy(num = "02")))
        assertFalse(available(seat.copy(disabled = true)))
        assertFalse(available(seat.copy(label = "已占用")))
        assertFalse(available(seat, seat.copy(x = 2)))
    }

    @Test fun historyRetainsUnknownIds() {
        val row = BookingRecord("1", "2", "01", 0, "", "", "")
        val other = row.copy(id = "")
        assertEquals(listOf(row, other, other), listOf(row, row, other, other).uniqueBookings())
    }
}
