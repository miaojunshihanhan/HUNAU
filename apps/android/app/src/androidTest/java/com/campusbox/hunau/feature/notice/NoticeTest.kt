package com.campusbox.hunau.feature.notice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.*
import com.campusbox.hunau.ui.theme.HUNAUTheme
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

class NoticeParsingTest {

    @Test fun parsePageAndRichDetail() {
        val data = JSONObject("""{"notices":{"lastGetId":34,"list":[{"uuid":"abc","idCode":123,
            "isread":"1","insertTime":1704067200000,"createrName":"教务处",
            "attachment":[{"title":"考试通知"}],"content":"<p>考试安排</p><ol><li>考场</li></ol>"}]}}""")
        val page = parsePage(data)
        val row = page.rows.single()
        assertEquals("34", page.next)
        assertEquals("123", row.id)
        assertEquals("2024-01-01 08:00", row.time)
        assertEquals("考试通知", row.title)
        assertTrue(row.read)
        assertTrue(row.body.contains("1. 考场"))
        val full = parseNotice(JSONObject().put("content",
            """<p>第一段</p><p>第二段</p><img src="/a.png"><a href="https://example.org/a.pdf">表格</a>"""), row)
        assertTrue(full.body.contains("第一段\n"))
        assertEquals(2, full.resources.size)
        assertTrue(full.resources.first().image)
        assertEquals("表格", full.resources.last().name)
        assertFalse(parsePage(JSONObject("""{"notices":{"list":[],"lastGetId":1}}""")).next.isNotEmpty())
    }

    @Test fun noticeTargetsAndRepairProgress() {
        val row = parseNotice(JSONObject("""{"uuid":"n","title":"放假问卷","sender":"学工系统",
            "content":"**重点** [作业](https://example.org/view)",
            "attachment":[{"attCloudDisk":{"fileName":"作业说明.pdf","objectId":"example"}}]}"""))
        assertTrue(row.survey)
        assertEquals(2, row.resources.size)
        assertTrue(row.resources.single { it.file }.extension == "pdf")
        assertTrue(row.resources.single { it.homework }.name == "作业")
        assertEquals("重点 作业", formattedNotice(row).text)
        val log = JSONObject("""{"description":"维修完成","chljg":"已更换配件<</file/download?id=demo>>"}""")
        assertEquals("维修完成\n已更换配件", com.campusbox.hunau.feature.repair.progressText(log))
    }

}

class NoticeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowScreenFiltersDetailAndBack() {
        val title = "关于本学期期末考试时间安排及考场注意事项的通知"
        val row = Notice("1","2",title,"摘要","教务处","2026-12-14 10:00",false)
        val api = object : Notices {
            override fun list(year: Int, cursor: String) = NoticePage(listOf(row), "")
            override fun detail(row: Notice) = row.copy(body = "通知正文内容\n".repeat(60))
            override fun mark(id: String) = Unit
        }
        var more by mutableStateOf(true)
        compose.setContent {
            val model = remember { NoticeModel(api, Dispatchers.Main.immediate) {} }
            HUNAUTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                    Box(Modifier.width(320.dp)) { NoticeScreen(model, 0.dp, more) { more = false } }
                }
            }
        }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        compose.onNodeWithText("未读").performClick()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText("通知详情").assertIsDisplayed()
        compose.onNodeWithText("关闭").performScrollTo().performClick()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.onNodeWithText("已读").performClick()
        compose.onNodeWithText(title).assertIsDisplayed()
    }
}
