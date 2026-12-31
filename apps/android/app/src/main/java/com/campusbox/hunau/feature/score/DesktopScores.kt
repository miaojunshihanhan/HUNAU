package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

private const val vpn = "https://webvpn.hunau.edu.cn"
private const val proxyCas = "$vpn/https/77777776706e697374686562657374210e03473ff678aae237e91e44aaddcc6d/cas/login"
private const val campus = "$vpn/http/77777776706e6973746865626573742117075065b065b1ed23b25545bb868160e0/jsxsd"
private const val service = "http://jwxt.hunau.edu.cn/jsxsd/sso.jsp"
private const val vpnService = "$vpn/login?cas_login=true"
private const val cas = "https://$SSO/cas/login"
private const val listUrl = "$campus/kscj/cjcx_list"
private const val agent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36"

internal class DesktopScores(
    private val session: CampusSession,
    builder: OkHttpClient.Builder = appHttpClientBuilder()
) {
    private val client = builder.cookieJar(session).followRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS).build()

    private fun visit(start: String, form: FormBody? = null): Pair<HttpUrl, String> {
        var url = start.toHttpUrl()
        repeat(10) { step ->
            require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
                (url.host == "webvpn.hunau.edu.cn" || (url.host == SSO && url.encodedPath == "/cas/login")))
            val request = Request.Builder().url(url).header("User-Agent", agent)
            if (step == 0 && form != null) {
                request.header("Origin", vpn).header("Referer", "$campus/kscj/cjcx_query").post(form)
            }
            client.newCall(request.build()).execute().use { response ->
                if (response.isRedirect) {
                    if (form != null) throw SessionExpired()
                    val next = response.header("Location")?.let(url::resolve) ?: throw SessionExpired()
                    // Keep the CAS service identifier intact, but deliver its callback over HTTPS via WebVPN.
                    url = if (next.newBuilder().query(null).fragment(null).build() == service.toHttpUrl()) {
                        "$campus/sso.jsp".toHttpUrl().newBuilder().encodedQuery(next.encodedQuery).build()
                    } else next
                } else {
                    if (response.code in listOf(401, 403)) throw SessionExpired()
                    if (!response.isSuccessful) throw ServiceHttpError(response.code)
                    return url to response.body!!.string()
                }
            }
        }
        throw SessionExpired()
    }

    private fun query(): Transcript {
        val form = FormBody.Builder().add("kksj", "").add("kcxz", "")
            .add("kcmc", "").add("xsfs", "all").build()
        return parseTranscript(visit(listUrl, form).second)
    }

    private fun hasTicket() = session.loadForRequest(listUrl.toHttpUrl()).any {
        it.name == "wengine_vpn_ticketwebvpn_hunau_edu_cn"
    }

    // 与正式查询共用同一把锁。预认证不请求成绩，也不触发统一认证续登。
    @Synchronized fun prepare() {
        if (!hasTicket()) authorize()
    }

    fun load(): Transcript = authorizedQuery(::query)

    fun loadExams(): List<LevelExam> = authorizedQuery {
        parseLevelExams(visit("$campus/kscj/djkscj_list").second)
    }

    @Synchronized private fun <T> authorizedQuery(query: () -> T): T {
        val expected = session.revision
        return try { queryWithTicket(query) } catch (_: SessionExpired) {
            session.renewIfUnchanged(expected)
            queryWithTicket(query)
        }
    }

    private fun <T> queryWithTicket(query: () -> T): T {
        if (hasTicket()) {
            try { return query() } catch (_: SessionExpired) { /* renew below */ }
        }
        authorize()
        return query()
    }

    private fun authorize() {
        // 票据失效时必须清掉旧的 WebVPN/JWXT 会话。否则入口页可能继续复用
        // 失效票据，跳转不会重新建立电脑端教务会话。
        session.clearDesktopCookies()
        val entry = visit("$vpn/login").first
        if (entry.encodedPath.endsWith("/cas/login") || entry.encodedPath == "/login") {
            val portal = visit("$cas?service="+encode(vpnService)).first
            if (portal.host != "webvpn.hunau.edu.cn" || portal.encodedPath.endsWith("/cas/login"))
                throw SessionExpired()
        }
        val target = "?service="+encode(service)
        fun home(url: HttpUrl) = url.toString().substringBefore('?').startsWith("$campus/framework/xsMain")
        // A fresh proxy session may not share the portal's CAS cookies.
        val proxyAuthorized = try {
            home(visit(proxyCas+target).first)
        } catch (_: SessionExpired) {
            false
        }
        if (!proxyAuthorized) {
            val directAuthorized = try {
                home(visit(cas+target).first)
            } catch (_: SessionExpired) {
                false
            }
            if (!directAuthorized) throw SessionExpired()
        }
    }
}

internal data class Transcript(val rows: List<Grade>, val summary: Map<String, String>)

internal fun parseTranscript(html: String): Transcript {
    val doc = Jsoup.parse(html)
    val table = doc.getElementById("dataList") ?: throw SessionExpired()
    val lines = table.select("tr")
    val headers = lines.first()?.children()?.map { it.text().replace(Regex("[\\s\\u00a0]+"), "") }.orEmpty()
    require(headers.containsAll(listOf("课程名称", "成绩", "开课学期")))
    val rows = lines.drop(1).mapNotNull { line ->
        val cells = line.children()
        if (cells.isEmpty() || (cells.size == 1 && line.text().contains("暂无"))) return@mapNotNull null
        require(cells.size > headers.indexOf("成绩") && cells.size > headers.indexOf("课程名称"))
        val fields = headers.zip(cells.map { it.text().trim() }).filter { (k, v) ->
            k.isNotBlank() && k != "序号" && v.isNotBlank()
        }.toMap()
        Grade(fields.getValue("课程名称"), fields["成绩"] ?: "暂无", fields["学分"], fields["课程编号"],
            fields["课程性质"], fields["课程属性"], fields["考试性质"], fields)
    }
    val text = doc.text()
    val summary = listOf("所修门数", "所修总学分", "平均学分绩点", "平均成绩").mapNotNull { label ->
        Regex(label + """\s*[:：]\s*(\d+(?:\.\d+)?)""").find(text)?.let { label to it.groupValues[1] }
    }.toMap()
    require(rows.isNotEmpty() || summary["所修门数"] == "0" || "暂无" in table.text())
    return Transcript(rows, summary)
}
