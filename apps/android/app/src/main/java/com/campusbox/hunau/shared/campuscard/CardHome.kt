package com.campusbox.hunau.shared.campuscard

import com.campusbox.hunau.core.session.*
import okhttp3.HttpUrl.Companion.toHttpUrl

internal fun loadCardHome(session: CampusSession): Pair<okhttp3.HttpUrl, String> {
    val task = java.util.concurrent.FutureTask { resolveHome(session) }
    val active = session.cardEntry.updateAndGet { it ?: task }!!
    try {
        active.run()
        return active.get()
    } catch (e: java.util.concurrent.ExecutionException) {
        throw e.cause ?: e
    } finally {
        if (active.isDone) session.cardEntry.compareAndSet(active, null)
    }
}

private fun resolveHome(session: CampusSession): Pair<okhttp3.HttpUrl, String> {
    val home = session.home ?: run {
        val endpoint = "https://auth.chaoxing.com/".toHttpUrl()
        val uid = session.loadForRequest(endpoint).firstOrNull { it.name.equals("_uid",true) || it.name.equals("uid",true) }?.value
        if (uid.isNullOrEmpty() || !uid.all(Char::isDigit)) throw SessionExpired()
        "https://auth.chaoxing.com/connect/oauth2/authorize?appid=5f1cdbd2506748a8a1d7cbe737e40d32&redirect_uri=http%3A%2F%2Ffin-serv.hunau.edu.cn%2Fhomecx%2FopenCXOAuthPage%3Furltype%3D1%26appId%3D5f1cdbd2506748a8a1d7cbe737e40d32%26appKey%3D8VT2Ov83Vv12M8ZC%26uid%3D$uid%26fidEnc%3Da915b52ee0aa18ad%26mappId%3D4556968%26formid%3Dnull&response_type=code&scope=snsapi_base&state=128516".toHttpUrl()
    }
    val (url, html) = session.page(home)
    if (url.host != CARD || url.queryParameter("openid").isNullOrEmpty()) throw SessionExpired()
    session.home = url
    return url to html
}
