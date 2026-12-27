package com.campusbox.hunau.feature.leave

import org.junit.Assert.*
import org.junit.Test

class SurveyBusTest {
    private val required = Question("q","日期",true,false,"3",emptyList(),emptyList())
    @Test fun datesAndPhone() {
        assertFalse(required.valid(emptyList()))
        assertFalse(required.valid(listOf("2025-02-29")))
        assertTrue(required.valid(listOf("2024-02-29")))
        assertFalse(required.copy(kind="2").valid(listOf("abc")))
        assertTrue(required.copy(kind="2").valid(listOf("00000000")))
    }
    @Test fun optionsAndStatus() {
        val q=required.copy(kind="",multi=true,choices=listOf("a" to "甲","b" to "乙"))
        assertTrue(q.valid(listOf("a","b")))
        assertFalse(q.valid(listOf("c")))
        val row=SurveyRow("id","问卷","","2000-01-01 00:00:00",false)
        assertEquals(3,row.status)
        assertEquals(2,row.copy(done=true).status)
        assertEquals(1,row.copy(end="").status)
    }
    @Test fun campusAndOffRoute() {
        assertEquals(9,nearest(devicePoint(28.185118,113.079127)))
        assertNull(project(1,BusPoint(0.0,0.0),90.0,8.0,null,1))
    }
    @Test fun directionAndArrival() {
        val bus=project(1,loop[9],180.0,10.0,null,1)!!
        assertEquals(1,bus.direction)
        assertEquals(1,bus.eta(10))
        assertTrue(bus.eta(6)>bus.eta(10))
        assertEquals(-1,project(1,loop[9],0.0,10.0,null,1)!!.direction)
    }
    @Test fun wrapAround(){
        val last=project(2,loop.last(),Double.NaN,0.0,null,1)!!
        assertEquals(1,project(2,loop.first(),Double.NaN,0.0,last,10001)!!.direction)
    }
}
