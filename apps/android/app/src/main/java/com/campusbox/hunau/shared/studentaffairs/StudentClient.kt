package com.campusbox.hunau.shared.studentaffairs

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl

private const val HOST = "xgxt.hunau.edu.cn"
internal const val STUDENT_ROOT = "https://$HOST/"

internal class StudentClient(private val session: CampusSession, private val page: String) {
    internal val client = appHttpClientBuilder().cookieJar(session).followRedirects(false)
        .retryOnConnectionFailure(false).build()

    private fun login() {
        val (url, _) = session.page("https://$SSO/cas/login?service=${encode(STUDENT_ROOT)}".toHttpUrl())
        if (url.host != HOST) throw SessionExpired()
    }

    internal fun recover(student: Long, revision: Long) {
        session.renewStudent(student) {
            try { login() } catch (_: SessionExpired) {
                session.renewIfUnchanged(revision)
                login()
            }
        }
    }

    internal fun request(path: String, params: Map<String,String> = emptyMap(), body: RequestBody? = null, referer: String = page): String {
        val url = (STUDENT_ROOT + "content/" + path).toHttpUrl().newBuilder().apply {
            params.forEach { (k,v) -> addQueryParameter(k,v) }
            addQueryParameter("_t_s_",System.currentTimeMillis().toString())
        }.build()
        val req = Request.Builder().url(url).header("Referer",referer).header("X-Requested-With","XMLHttpRequest")
            .header("Accept","*/*").apply { if (body != null) post(body) }.build()
        val student = session.studentRevision
        val revision = session.revision
        repeat(2) { attempt ->
            client.newCall(req).execute().use { response ->
                val data = response.body?.string().orEmpty().trim()
                // 网关超时也可能返回 HTML，保留 HTTP 状态供只读请求判断是否重试。
                if (response.code == 408 || response.code >= 500) throw com.campusbox.hunau.core.network.ServiceHttpError(response.code)
                if (response.isRedirect || response.code in setOf(401,403) || data.contains("请重新登录") || data.contains("未登录") || data.startsWith("<") || data.startsWith("cas/login")) {
                    if (attempt > 0 || body != null) throw SessionExpired()
                } else {
                    if (!response.isSuccessful) throw com.campusbox.hunau.core.network.ServiceHttpError(response.code)
                    return data
                }
            }
            recover(student,revision)
        }
        throw SessionExpired()
    }
}
