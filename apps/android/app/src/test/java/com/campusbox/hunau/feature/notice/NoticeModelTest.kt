package com.campusbox.hunau.feature.notice

import com.campusbox.hunau.core.session.SessionExpired
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class NoticeModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val a = Notice("a", "11", "标题", "摘要", "", "", false)
    private val b = a.copy(uuid = "b", id = "12")
    private var expired = false
    private var fail = false
    private var marked = ""
    private var requestedYear = 0
    private val source = object : Notices {
        override fun list(year: Int, cursor: String): NoticePage {
            requestedYear = year
            if (fail) error("offline")
            if (year == 2000) throw SessionExpired()
            if (year == 2001) return NoticePage(emptyList(), "")
            return NoticePage(if (cursor.isEmpty()) listOf(a) else listOf(a, b), "next")
        }
        override fun detail(row: Notice): Notice {
            if (fail) error("offline")
            return row.copy(body = "完整正文")
        }
        override fun mark(id: String) {
            if (id == "12" && marked.isEmpty()) error("offline")
            marked = id
        }
    }
    @Test fun noticeTargetsAndFormatting() {
        val survey = a.copy(sender = "学工系统", title = "假期问卷")
        assertTrue(survey.survey)
        assertFalse(survey.copy(sender = "学院").survey)
        assertFalse(survey.copy(title = "放假通知").survey)
        assertTrue(homeworkLink("附件", "https://example.org/mooc-ans/work/view"))
        assertTrue(homeworkLink("课程作业", "https://example.org/detail"))
        assertFalse(homeworkLink("说明", "https://example.org/network/index"))
        val rich = noticeHtml(org.jsoup.Jsoup.parseBodyFragment(
            """**重点**<br><u style="color:rgb(255,0,0)">提醒</u>"""
        ).body())
        assertTrue(rich.contains("<b>重点</b>"))
        assertTrue(rich.contains("#ff0000"))
        assertTrue(rich.contains("<u>"))
    }

    private fun model() = NoticeModel(source, dispatcher) { expired = true }
    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun reset() = Dispatchers.resetMain()

    @Test fun paginationRetryAndYearChange() {
        val m = model()
        assertEquals(m.currentYear, requestedYear)
        assertTrue(m.hasMore)
        fail = true
        m.load(true)
        assertNotNull(m.error)
        assertEquals(listOf(a), m.rows)
        fail = false
        m.retry()
        assertEquals(listOf(a,b), m.rows)
        assertFalse(m.hasMore)
        m.changeYear(2001)
        assertTrue(m.rows.isEmpty())
        m.changeYear(2000)
        assertTrue(expired)
    }

    @Test fun detailMustSucceedBeforeMarking() {
        val m = model()
        fail = true
        m.open(a)
        assertNotNull(m.detailError)
        assertEquals("", marked)
        fail = false
        m.open(a)
        assertEquals("11", marked)
        assertTrue(m.rows.single().read)
        assertEquals("完整正文", m.selected?.body)
        m.close()
        assertNull(m.selected)
    }

    @Test fun readFailurePreservesBodyAndCanRetry() {
        val m = model()
        m.load(true)
        m.open(b)
        assertTrue(m.readError)
        assertFalse(m.rows.last().read)
        assertEquals("完整正文", m.selected?.body)
        marked = "retry"
        m.mark()
        assertEquals("12", marked)
        assertTrue(m.rows.last().read)
        assertFalse(m.readError)
    }
}
