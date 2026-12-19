package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test

class AvailabilityTest {
    @Test fun capturedDecember13() {
        assertEquals(1797091200000L,timestamp("2026-12-13"))
        val blocked = setOf("8_9","9_10","11_12","14_15")
        val result = availability(FULL_DAY,emptyList(),blocked)
        assertEquals(FULL_DAY,result.message)
        assertEquals(4,result.slots.size)
        assertTrue(result.slots.all { it.value in result.full })
    }
    @Test fun partialAndUnknown() {
        val slots = listOf(Choice("8_9","早"),Choice("9_10","晚"))
        assertEquals(setOf("8_9"),availability("",slots,setOf("8_9")).full)
        assertEquals(FULL_DAY,availability("",slots,setOf("8_9","9_10")).message)
        assertNotEquals(FULL_DAY,availability("",emptyList(),emptySet()).message)
    }
}
