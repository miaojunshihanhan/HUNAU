package com.campusbox.hunau.feature.water

import okhttp3.FormBody
import org.junit.Assert.*
import org.junit.Test

class WaterRequestTest {
    @Test fun requestsMatchCampusForms() {
        val routes = mapOf(WaterAction.ListDevices to "getBindTermList", WaterAction.Start to "termcodeOpenValve", WaterAction.End to "endUse")
        for ((action, path) in routes) {
            val request = waterRequest(action, "sample", "000123")
            assertEquals("POST", request.method)
            assertEquals("https://fin-serv.hunau.edu.cn/boiling/$path", request.url.toString())
            val form = request.body as FormBody
            assertEquals("openid", form.name(0))
            assertEquals("sample", form.value(0))
            if (action == WaterAction.ListDevices) assertEquals(1, form.size)
            else {
                assertEquals(2, form.size)
                assertEquals("poscode", form.name(1))
                assertEquals("000123", form.value(1))
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun incompleteNumberCannotCreateCommand() {
        waterRequest(WaterAction.Start, "sample", "123")
    }
}
