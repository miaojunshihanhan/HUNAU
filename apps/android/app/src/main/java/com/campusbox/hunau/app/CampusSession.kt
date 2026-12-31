package com.campusbox.hunau.app

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

internal open class CampusException(val reason: String, val code: String? = null, cause: Throwable? = null) : Exception(reason, cause)
internal class SessionExpired : CampusException("认证会话已失效，请重新登录")
internal class LoginProblem(message: String, code: String? = null) : CampusException(message, code)
internal const val SSO = "sso.hunau.edu.cn"
internal const val CARD = "fin-serv.hunau.edu.cn"
private const val PORTAL = "portal.hunau.edu.cn"
private val hosts = setOf(SSO, "xgxt.hunau.edu.cn", PORTAL, CARD, "bxpt.hunau.edu.cn", "auth.chaoxing.com", "passport2.chaoxing.com", "passport2-api.chaoxing.com")
internal fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

internal class CampusSession(val account: String, initial: List<Cookie> = emptyList()) : CookieJar {
    private val jar = initial.toMutableList()
    @Volatile private var reauthenticateHandler: (() -> Unit)? = null
    internal fun attachReauthentication(handler: () -> Unit) { reauthenticateHandler = handler }
    internal fun reauthenticate() {
        reauthenticateHandler?.invoke() ?: throw SessionExpired()
    }
    @Volatile var revision = 0L
        private set
    private val renewalLock = Any()
    fun renewIfUnchanged(expected: Long) = synchronized(renewalLock) {
        if (revision == expected) reauthenticate()
    }

    fun checkRestoredSession() {
        val service = encode("https://$PORTAL/login")
        page("https://$SSO/cas/login?service=$service".toHttpUrl())
    }

    @Volatile var studentRevision = 0L
        private set
    private val studentLock = Any()
    fun renewStudent(expected: Long, login: () -> Unit) = synchronized(studentLock) {
        if (studentRevision == expected) {
            synchronized(this) { jar.removeAll { it.domain == "xgxt.hunau.edu.cn" } }
            login()
            studentRevision++
        }
    }

    @Synchronized internal fun replaceFrom(other: CampusSession) {
        jar.clear()
        jar.addAll(other.snapshot())
        home = other.home
        revision++
    }
    @Synchronized fun clearRepairCookies() { jar.removeAll { it.domain == "bxpt.hunau.edu.cn" } }
    @Synchronized fun clearDesktopCookies() {
        // WebVPN may persist cookies either as a host cookie or as a parent-domain
        // cookie.  Match both forms so an expired ticket cannot poison the next
        // desktop-auth attempt.
        jar.removeAll { cookie ->
            cookie.domain == "webvpn.hunau.edu.cn" ||
                cookie.domain.endsWith(".webvpn.hunau.edu.cn") ||
                cookie.domain == "jwxt.hunau.edu.cn" ||
                cookie.domain.endsWith(".jwxt.hunau.edu.cn")
        }
    }
    @Synchronized fun snapshot() = jar.filter { it.expiresAt > System.currentTimeMillis() }
    @Synchronized override fun loadForRequest(url: HttpUrl) = snapshot().filter { it.matches(url) }
    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            jar.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > System.currentTimeMillis()) jar.add(cookie)
        }
    }
    private val client = appHttpClientBuilder().cookieJar(this).followRedirects(false).retryOnConnectionFailure(false).build()
    val cardEntry = java.util.concurrent.atomic.AtomicReference<java.util.concurrent.FutureTask<Pair<HttpUrl, String>>?>()
    @Volatile var home: HttpUrl? = null
    fun page(start: HttpUrl, fields: List<Pair<String,String>>? = null, referer: HttpUrl? = null, ajax: Boolean = false): Pair<HttpUrl,String> {
        val expected = revision
        var renewed = false
        while (true) {
            try {
                val result = pageOnce(start, fields, referer, ajax)
                if (!renewed && reauthenticateHandler != null && fields == null && looksLikeSsoLoginPage(result)) {
                    renewed = true
                    renewIfUnchanged(expected)
                    continue
                }
                return result
            } catch (e: SessionExpired) {
                if (renewed || reauthenticateHandler == null || fields != null) throw e
                renewed = true
                renewIfUnchanged(expected)
            }
        }
    }

    private fun pageOnce(start: HttpUrl, fields: List<Pair<String,String>>?, referer: HttpUrl?, ajax: Boolean): Pair<HttpUrl,String> {
        var url = start
        var form = fields
        repeat(14) {
            require(url.host in hosts && url.port == 443 && url.isHttps && url.username.isEmpty() && url.password.isEmpty())
            val request = Request.Builder().url(url)
            if (referer?.host == url.host) request.header("Referer",referer.toString())
            if (ajax) request.header("X-Requested-With","XMLHttpRequest")
            form?.let { pairs ->
                require(url.host == SSO)
                val body = FormBody.Builder()
                pairs.forEach { (k,v) -> body.add(k,v) }
                request.header("Origin","https://$SSO").post(body.build())
            }
            client.newCall(request.build()).execute().use { response ->
                if (response.isRedirect) {
                    check(!ajax && (form == null || response.code in listOf(301,302,303)))
                    val next = requireNotNull(url.resolve(requireNotNull(response.header("Location"))))
                    url = if (!next.isHttps && next.host in hosts && next.port == 80) next.newBuilder().scheme("https").port(443).build() else next
                    form = null
                } else {
                    if (response.code == 401) throw SessionExpired()
                    if (!response.isSuccessful) throw ServiceHttpError(response.code)
                    return url to response.body!!.string()
                }
            }
        }
        throw LoginProblem("认证跳转次数过多，请重新登录")
    }

    private fun looksLikeSsoLoginPage(page: Pair<HttpUrl, String>): Boolean {
        if (page.first.host != SSO) return false
        val body = page.second
        return body.contains("CIMS.init", ignoreCase = true) ||
            body.contains("id=\"casLoginForm\"", ignoreCase = true) ||
            body.contains("name=\"execution\"", ignoreCase = true)
    }
    fun login(password: String) {
        val service = "https://$PORTAL/login"
        val (parent, html) = page("https://$SSO/cas/login?service=${encode(service)}".toHttpUrl())
        require(parent.host == SSO)
        val doc = Jsoup.parse(html)
        val config = Regex("""CIMS\.init\s*\(\s*\{(.*?)\}\s*\)""", RegexOption.DOT_MATCHES_ALL).find(doc.select("script:not([src])").joinToString("\n"){ it.data() })?.groupValues?.get(1) ?: throw LoginProblem("未识别学校登录页面")
        fun option(key: String, fallback: String = ""): String {
            val pattern = Regex("""(?:^|,)\s*$key\s*:\s*("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')\s*(?=,|$)""")
            val literal = pattern.find(config.trim())?.groupValues?.get(1) ?: return fallback
            return org.json.JSONTokener(literal).nextValue() as String
        }
        if (option("username").isNotEmpty() || config.contains("submit_callback")) throw LoginProblem("本次登录需要额外验证")
        val signatures = option("sig_request").split(':')
        require(signatures.size == 2)
        val base = (option("host").trimEnd('/')+"/").toHttpUrl()
        require(base.host == SSO)
        val frame = base.resolve("login.html")!!.newBuilder()
        mapOf("view" to "frame","type" to "0","sign" to signatures.first(),"parent" to parent.toString(),"version" to option("version","v2"),"email" to option("email"),"reAuthError" to option("reAuthError")).forEach { (k,v) -> frame.addQueryParameter(k,v) }
        val iframe = frame.build()
        require(page(iframe,referer=parent).first == iframe)
        val sign = encode(signatures.first()).replace("%7C","|")
        val app = parent.queryParameter("service").orEmpty()
        fun api(path: String, params: Map<String,String>, get: Boolean = false): JSONObject {
            val target = base.resolve("api/verify/"+path)!!.newBuilder()
            if (get) params.forEach { (k,v) -> target.addQueryParameter(k,v) }
            val result = JSONObject(page(target.build(), if (get) null else params.toList(), iframe, true).second)
            val code = result.optString("status")
            val reason = when (code) {
                "1000" -> return result
                "9011" -> "账号、密码或验证码校验失败"
                "9052" -> "学号或密码错误"
                "90091" -> "需要图形验证码，请在学校认证页完成验证"
                "9401" -> "请先在学校认证页初始化或重置密码"
                "9009" -> "会话已过期或需要其他认证方式，请重新登录"
                "9001" -> "认证签名失效，请重新登录"
                "9005" -> "登录过于频繁，请稍后重试"
                else -> "学校认证服务拒绝了本次登录"
            }
            val stage = when (path) {
                "getqrcode" -> "初始化认证"
                "othertype" -> "申请密码校验参数"
                else -> "校验密码"
            }
            throw LoginProblem("$stage：$reason", code.takeIf { it.matches(Regex("[0-9]{1,10}")) })
        }
        val policy = api("getqrcode",mapOf("type" to "0","sign" to sign,"username" to "","urlCode" to app),true)
        if (policy.optString("policy") !in listOf("0","1") || "8" !in policy.optString("authtypes").split(',')) throw LoginProblem("学校要求其他验证方式")
        val common = mapOf("sign" to sign,"username" to account,"type" to "8","appUrl" to app)
        val issued = api("othertype",common).getJSONObject("response_body")
        require(issued.getString("encryptor") == "INTERNATIONAL")
        val token = issued.getString("token")
        val key = issued.getString("publicKey").replace(Regex("-----[^-]+-----|\\s+"),"")
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        rsa.init(Cipher.ENCRYPT_MODE,KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key))))
        val encrypted = Base64.getEncoder().encodeToString(rsa.doFinal(("$password|$token").toByteArray()))
        val proof = api("checkAuthcode",common + mapOf("token" to token,"authcode" to encrypted,"vericode" to "","verificationcode" to "","uuid" to "")).getJSONObject("response_body").getString("usersign")
        val field = option("postArgument","sig_response")
        val hidden = doc.getElementById(option("formid"))!!.select("input[type=hidden][name]:not([disabled])").map { it.attr("name") to it.attr("value") }.filter { it.first != field }
        require(hidden.any { it.first == "execution" && it.second.isNotEmpty() })
        val (landing, content) = page(parent.resolve(option("postaction"))!!,hidden + (field to (proof+":"+signatures.last())),parent)
        val info = Jsoup.parse(content).select("div.infoTxt").singleOrNull()?.text().orEmpty()
        if (landing.host != PORTAL || Regex("""(?:学工号|学号|工号)\s*[：:]\s*([\w.@-]+)""").find(info)?.groupValues?.get(1) != account) throw LoginProblem("未能确认门户账号身份")
    }
}
