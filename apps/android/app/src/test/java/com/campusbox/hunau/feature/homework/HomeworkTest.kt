package com.campusbox.hunau.feature.homework

import org.junit.Assert.*
import org.junit.Test
import com.campusbox.hunau.core.session.SessionExpired

class HomeworkTest {
    private fun parse(status: String = "未提交", time: String = "剩余2天3小时5分钟", icon: String = "") =
        parseHomework("""<li onclick="goTask()" data="https://a.chaoxing.com/?taskrefId=1&amp;courseId=2&amp;clazzId=3">
            <div class="spanImg"><img src="$icon"></div><div role="option"><p>实验报告</p>
            <span class="status">$status</span><span>《化学》</span><span>$time</span></div></li>""",0).single()

    @Test fun deadlineAndLink() {
        val row = parse()
        assertEquals(51 * HOUR + 300000L,row.due)
        assertTrue(row.url.endsWith("phone/task-work?taskrefId=1&courseId=2&classId=3&ut=s"))
        assertNull(parse(time="剩余未知").window(0))
        assertTrue(homeworkLink("https://example.com/").isEmpty())
    }
    @Test fun belowOneDay() {
        val row = parse(time="剩余23小时59分钟")
        assertEquals(1439 * 60000L,row.due)
        assertEquals(24,row.window(0))
        assertEquals(row.due,parse(time="限时1小时，剩余23小时59分钟").due)
        assertEquals(row.due,row.stabilize(row.copy(due=24*HOUR)).due)
    }
    @Test fun thresholdsAndChanges() {
        val row = parse().copy(due=49*HOUR)
        assertNull(row.window(0))
        assertEquals(48,row.window(HOUR))
        assertEquals(24,row.window(25*HOUR))
        assertEquals(Submission.Closed,row.status(49*HOUR))
        assertNull(row.window(49*HOUR))
        assertEquals(row,row.copy(due=49*HOUR+59000).stabilize(row))
        assertNull(row.copy(due=80*HOUR).stabilize(row).window(25*HOUR))
        assertEquals(Submission.Done,parse("已提交").state)
        assertEquals(Submission.Closed,parse(icon="task-work-gray.png").state)
    }
    @Test(expected=SessionExpired::class) fun login() { parseHomework("<form>登录</form>",0) }
}
