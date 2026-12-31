package com.campusbox.hunau.core.network

import com.campusbox.hunau.core.session.*
import okhttp3.OkHttpClient
import okhttp3.Response

internal const val GLOBAL_DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 16; PLC110 Build/BP2A.250605.015; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.7827.91 Mobile Safari/537.36 " +
            "(schild:00000000000000000000000000000000) (device:PLC110) Language/zh_CN " +
            "com.chaoxing.mobile/ChaoXingStudy_3_6.7.2_android_phone_10936_311 " +
            "(@Kalimdor)_00000000000000000000000000000000"

private const val REPLAYED_AUTH_REQUEST = "X-HUNAU-Auth-Replayed"

internal fun appHttpClientBuilder(session: CampusSession? = null) = OkHttpClient.Builder().addInterceptor { chain ->
    val request = chain.request().newBuilder()
        .header("User-Agent", GLOBAL_DEFAULT_USER_AGENT)
        .build()
    val expected = session?.revision
    val response = chain.proceed(request)
    if (request.method != "GET" || session == null || request.header(REPLAYED_AUTH_REQUEST) != null || !looksLikeExpiredSso(response)) {
        return@addInterceptor response
    }

    response.close()
    session.renewIfUnchanged(requireNotNull(expected))
    chain.proceed(request.newBuilder().header(REPLAYED_AUTH_REQUEST, "1").build())
}

private fun looksLikeExpiredSso(response: Response): Boolean {
    val url = response.request.url
    val location = response.header("Location")
        ?.let { runCatching { url.resolve(it) }.getOrNull() }
    if (location?.let { it.host == SSO && it.encodedPath.contains("/cas/login", ignoreCase = true) } == true) {
        return true
    }
    if (response.code == 401 && url.host in setOf(SSO, "portal.hunau.edu.cn", "bxpt.hunau.edu.cn", "xgxt.hunau.edu.cn")) {
        return true
    }
    if (response.code !in 200..299) return false
    val body = response.peekBody(128 * 1024L).string()
    return isLoginForm(url.host, body)
}

internal fun isLoginForm(host: String, body: String) = host == SSO && (
        body.contains("CIMS.init", ignoreCase = true) ||
            body.contains("id=\"casLoginForm\"", ignoreCase = true) ||
            body.contains("name=\"execution\"", ignoreCase = true)
)
