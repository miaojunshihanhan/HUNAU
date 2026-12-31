package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.CampusSession
import com.campusbox.hunau.core.session.SessionExpired
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class DesktopScoresTest {
    private val html = """
        所修门数：2 所修总学分: 5 平均学分绩点：3.25 平均成绩：85
        <table id="dataList">
        <tr><th>开课学期</th><th>课程名称</th><th>成绩</th><th>绩点</th><th>备注</th><th>平时 成绩</th><th>期末成绩</th></tr>
        <tr><td>2025-1</td><td>A &amp; B</td><td><a>59</a></td><td>0</td><td>补考</td><td>89</td><td>0</td></tr>
        <tr><td>2025-2</td><td>A &amp; B</td><td>优秀</td><td>4</td><td></td></tr>
        </table>
    """

    @Test fun preservesAttemptsAndOfficialSummary() {
        val result = parseTranscript(html)
        assertEquals(2, result.rows.size)
        assertEquals("3.25", result.summary["平均学分绩点"])
        assertEquals("A & B", result.rows.first().name)
        assertTrue(result.rows.first().failed)
        assertEquals("89", result.rows.first().usual)
        assertEquals("0", result.rows.first().finalExam)
        assertEquals("0", result.rows.first().points)
        assertNull(result.rows.last().usual)
        assertNull(result.rows.last().finalExam)
        assertEquals("补考", result.rows.first().fields["备注"])
        assertEquals("4", result.rows.last().fields["绩点"])
    }

    @Test(expected = SessionExpired::class)
    fun rejectsLoginPage() { parseTranscript("<form>请登录</form>") }

    @Test fun followsSchoolRedirectsBeforePosting() {
        val session = CampusSession("test")
        var step = -2
        val builder = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url
            assertTrue(url.isHttps)
            val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("test")
            val location = when (step++) {
                -2 -> {
                    assertEquals("/login", url.encodedPath)
                    "/https/proxy/cas/login"
                }
                -1 -> null
                0 -> url.queryParameter("service") + "&ticket=test"
                1 -> null
                2 -> url.queryParameter("service") + "?ticket=test"
                3 -> {
                    assertEquals("webvpn.hunau.edu.cn", url.host)
                    assertTrue(url.encodedPath.endsWith("/jsxsd/sso.jsp"))
                    "sso.jsp"
                }
                4 -> "framework/xsMainV.jsp"
                5 -> {
                    session.saveFromResponse(url, listOf(Cookie.Builder()
                        .name("wengine_vpn_ticketwebvpn_hunau_edu_cn").value("test")
                        .hostOnlyDomain(url.host).path("/").build()))
                    null
                }
                else -> {
                    assertTrue(url.encodedPath.endsWith("/kscj/cjcx_list"))
                    val body = req.body as FormBody
                    assertEquals(listOf("kksj", "kcxz", "kcmc", "xsfs"), (0 until body.size).map(body::name))
                    assertEquals("all", body.value(3))
                    null
                }
            }
            if (location != null) response.header("Location", location)
            response.code(if (location == null) 200 else 302).body(html.toResponseBody()).build()
        }
        val desktop = DesktopScores(session, builder)
        desktop.prepare()
        assertEquals(6, step) // 预认证到达教务首页后停止，不读取成绩。
        desktop.prepare()
        assertEquals(6, step)
        assertEquals(2, desktop.load().rows.size)
        assertEquals(7, step)
    }
}
