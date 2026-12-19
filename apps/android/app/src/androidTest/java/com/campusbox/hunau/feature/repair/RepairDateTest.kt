package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test

class RepairDateTest {
    @Test fun serverMessageAndDateChange() {
        val form = Form(catalogs.first(),obj("id" to "demo","apply_user" to "user"),"node",
            obj("components" to arr(obj("name" to "yyrq"),obj("name" to "yywxsj"))),emptyList(),"type")
        val params = form.dateChange(mapOf("yyrq" to 1797091200000L,"yywxsj" to "old"))
        assertEquals("fieldChange",params.getJSONObject(1).getString("type"))
        val data = params.getJSONObject(2).getJSONObject("data")
        assertTrue(data.isNull("yywxsj"))
        assertEquals(1797091200000L,data.getLong("yyrq"))
        val message = "当天无可预约时段，请重新选择预约日期"
        assertEquals(message,dateValidation(obj("validate" to obj("form" to arr(obj("message" to message))))))
        assertEquals("",dateValidation(obj("validate" to obj("form" to arr()))))
        assertTrue(runCatching { dateValidation(obj()) }.isFailure)
    }
}
