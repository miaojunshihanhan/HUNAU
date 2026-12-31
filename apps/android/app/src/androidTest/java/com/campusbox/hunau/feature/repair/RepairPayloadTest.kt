package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test

class RepairPayloadTest {
    @Test fun formFieldsAndActions() {
        for (c in catalogs) {
            val meta = obj("components" to arr(
                obj("name" to "group","editor" to "group"),
                obj("name" to "wtmsh","editor" to "textarea","validate" to obj("required" to true)),
                obj("name" to "scwttp","editor" to "upload"),
                obj("name" to "yyrq","editor" to "datepicker"),
                obj("name" to "location","editor" to "reference")),
                "rules" to arr(obj("rule_id" to "rule")))
            val send = obj("id" to "send","display_name" to "提交")
            val save = obj("id" to "save","name" to "保存草稿")
            val initial = obj("id" to "draft","wtmsh" to "原有内容")
            val form = Form(c,initial,"start",meta,listOf(send,save),"type")
            assertEquals(4,form.fields.size)
            assertTrue(form.fields.single { it.key == "wtmsh" }.required)
            assertTrue(form.fields.single { it.key == "scwttp" }.upload)
            val payload = form.params(mapOf("location" to obj("id" to "room"),"yyrq" to "1970-01-01 08:00"),true)
            assertEquals("save",payload.getString(0))
            val data = payload.getJSONArray(1).getJSONObject(1)
            assertEquals("原有内容",data.getString("wtmsh"))
            assertEquals(0,data.getInt("scwttp"))
            assertEquals("room",data.getString("location"))
            assertEquals(0L,data.getLong("yyrq"))
            assertEquals(c.id,payload.getJSONArray(1).getJSONObject(2).getString("service_catalog"))
            assertEquals("send",form.params(emptyMap(),false).getString(0))
            val noDraft = Form(c,initial,"start",meta,listOf(send),"type")
            assertTrue(runCatching { noDraft.params(emptyMap(),true) }.isFailure)
        }
    }

    @Test fun sampleOrderAndCancellation() {
        val order = Order(obj("id" to "example","service_catalog" to obj("id" to "ffa62964-9539-11ec-a409-0f7763ad71f7"),
            "flow_status" to obj("id" to "CLOSED","display_name" to "已完成"),"type" to obj("id" to "t"),
            "wtmsh" to "阳光平台无法提交咨询意见建议"))
        assertEquals("已完成",order.status)
        assertEquals("业务系统报修",order.catalog?.title)
        val params = order.actionParams(obj("id" to "cancel","possessor" to "node"),"测试","account")
        assertEquals("cancel",params.getString(0))
        assertEquals("node",params.getJSONArray(1).getJSONObject(0).getString("node"))
    }
}
