package com.campusbox.hunau.shared.academic

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

private const val host = "ydjwxt.hunau.edu.cn"
private fun authorize(uid: String) = "https://auth.chaoxing.com/connect/oauth2/authorize?appid=ccf57937af7e40dcbdef0523e05e5ddd&redirect_uri=https%3A%2F%2Fydjwxt.hunau.edu.cn%2Fnjwhd%2Flogin%2Foauth2%3FappId%3Dccf57937af7e40dcbdef0523e05e5ddd%26appKey%3D1D13d6neUcz6c20f%26uid%3D$uid%26fidEnc%3Da915b52ee0aa18ad%26mappId%3D6127153%26formid%3D&response_type=code&scope=snsapi_base&state=128516"
private val authHosts = setOf(host, SSO, "portal.hunau.edu.cn", "auth.chaoxing.com", "passport2.chaoxing.com", "passport2-api.chaoxing.com")
private val tokenPattern = Regex("""["']?token["']?\s*[:=,]\s*["']([A-Za-z0-9._-]{16,})["']""", RegexOption.IGNORE_CASE)

internal class AcademicGateway(private val session: CampusSession) {
    private val client = appHttpClientBuilder(session).cookieJar(session).followRedirects(false).build()
    private val agent = "Mozilla/5.0 (Linux; Android 16; MEIZU 20 Build/BQ2A.251110.001-BP2A.250605.031.A3; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/147.0.7727.55 Mobile Safari/537.36 (device:MEIZU 20) Language/zh_CN com.chaoxing.mobile.hunannongyedaxue/ChaoXingStudy_1000257_5.3_android_phone_53_234 (Kalimdor)"

    fun token(): String {
        val auth = "https://auth.chaoxing.com/".toHttpUrl()
        val uid = session.loadForRequest(auth).firstOrNull { it.name.equals("_uid", true) || it.name.equals("uid", true) }?.value
        if (uid.isNullOrEmpty() || !uid.all(Char::isDigit)) throw SessionExpired()
        var url = authorize(uid).toHttpUrl()
        var previous: HttpUrl? = null
        repeat(12) {
            require(url.isHttps && url.port == 443 && url.host in authHosts && url.username.isEmpty() && url.password.isEmpty())
            if (url.host == host) {
                val fragmentQuery = url.encodedFragment?.substringAfter('?', "")
                val token = url.queryParameter("token") ?: url.newBuilder().encodedQuery(fragmentQuery).build().queryParameter("token")
                if (!token.isNullOrBlank()) return token
            }
            val request = Request.Builder().url(url).header("User-Agent", agent)
            previous?.let { request.header("Referer", if (it.host == url.host) it.toString() else "https://${it.host}/") }
            client.newCall(request.build()).execute().use { response ->
                if (response.isRedirect) {
                    previous = url
                    url = response.header("Location")?.let(url::resolve) ?: throw CampusException("教务授权跳转异常")
                } else {
                    if (response.code >= 500) throw com.campusbox.hunau.core.network.ServiceHttpError(response.code)
                    if (response.isSuccessful && url.host == host) {
                        tokenPattern.find(response.body?.string().orEmpty())?.let { return it.groupValues[1] }
                    }
                    throw SessionExpired()
                }
            }
        }
        throw CampusException("教务授权跳转次数过多")
    }

    fun week(token: String, week: Int) =
        post(token, "https://$host/njwhd/student/curriculum?week=$week&kbjcmsid=".toHttpUrl())

    fun grades(token: String, semester: String?): JSONObject {
        val url = if (semester == null) "https://$host/njwhd/semesterList".toHttpUrl()
        else "https://$host/njwhd/student/termGPA".toHttpUrl().newBuilder()
            .addQueryParameter("semester", semester).addQueryParameter("type", "1").build()
        return post(token, url)
    }

    private fun post(token: String, url: HttpUrl): JSONObject {
        val request = Request.Builder().url(url)
            .post("".toRequestBody("application/json".toMediaType()))
            .header("token", token).header("User-Agent", agent).header("Origin", "https://$host")
            .header("Referer", "https://$host/hnnydx/").header("Accept", "application/json, text/plain, */*").build()
        client.newCall(request).execute().use { response ->
            if (response.code in listOf(401, 403) || response.isRedirect) throw SessionExpired()
            if (!response.isSuccessful) throw com.campusbox.hunau.core.network.ServiceHttpError(response.code)
            val json = JSONObject(response.body!!.string())
            if (json.optString("code") in listOf("401", "403")) throw SessionExpired()
            return json
        }
    }
}
