package com.campusbox.hunau.feature.update

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal const val REPO = "https://github.com/miaojunshihanhan/HUNAU"
/** Public R2 custom domain or r2.dev domain. Do not put the bucket name here. */
internal const val R2_PUBLIC_BASE_URL = "https://pub-fa8bbfa567f84511852b04303cdd9540.r2.dev"
private const val R2_OBJECT_PREFIX = "HUNAU_releases"
internal data class Release(val tag: String, val notes: String, val apk: String?)

internal fun compareVersions(left: String, right: String): Int {
    fun parts(value: String): List<Int> {
        val normalized = value.removePrefix("v")
        require(normalized.matches(Regex("[0-9]+(\\.[0-9]+)*")))
        return normalized.split('.').map(String::toInt)
    }
    val a = parts(left)
    val b = parts(right)
    for (i in 0 until maxOf(a.size, b.size)) {
        val order = (a.getOrNull(i) ?: 0).compareTo(b.getOrNull(i) ?: 0)
        if (order != 0) return order
    }
    return 0
}

internal fun androidRelease(tag: String, notes: String, names: List<String>): Release? {
    if (!tag.startsWith("v") || runCatching { compareVersions(tag, "0") }.isFailure) return null
    val apks = names.filter { name ->
        name.endsWith(".apk", true) && name.none { it == '/' || it == '\\' || it.isISOControl() }
    }
    val asset = apks.firstOrNull { it.matches(Regex("HUNAU-release-ver[0-9]+(?:\\.[0-9]+)*\\.apk", RegexOption.IGNORE_CASE)) }
        ?: apks.firstOrNull { it.contains("universal", true) }
        ?: apks.firstOrNull { it == "app-release.apk" }
        ?: apks.singleOrNull()?.takeUnless { Regex("arm|x86|mips", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        ?: return null
    val url = "$R2_PUBLIC_BASE_URL/$R2_OBJECT_PREFIX/".toHttpUrl().newBuilder().addPathSegment(asset).build()
    return Release(tag, notes, url.toString())
}

private fun parseRelease(data: JSONObject): Release? {
    if (data.getBoolean("draft") || data.getBoolean("prerelease")) return null
    val assets = data.getJSONArray("assets")
    val names = (0 until assets.length()).mapNotNull { index ->
        val asset = assets.getJSONObject(index)
        asset.getString("name").takeIf { asset.optString("state") == "uploaded" && asset.optLong("size") > 0 }
    }
    return androidRelease(data.getString("tag_name"), if (data.isNull("body")) "" else data.getString("body"), names)
}

private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 3500
    readTimeout = 4500
}

internal data class ReleasePage(val releases: List<Release>, val hasNext: Boolean)

internal fun latestRelease(load: (Int) -> ReleasePage = ::loadPage): Release? {
    var page = 1
    var best: Release? = null
    do {
        val result = load(page++)
        for (release in result.releases) {
            if (best == null || compareVersions(release.tag, best.tag) > 0) best = release
        }
    } while (result.hasNext)
    return best
}

private fun loadPage(page: Int): ReleasePage {
    val connection = connect("https://api.github.com/repos/miaojunshihanhan/HUNAU/releases?per_page=100&page=$page")
    try {
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        check(connection.responseCode == 200)
        val rows = connection.inputStream.bufferedReader().use { JSONArray(it.readText()) }
        val releases = (0 until rows.length()).mapNotNull { parseRelease(rows.getJSONObject(it)) }
        return ReleasePage(releases, connection.getHeaderField("Link").orEmpty().contains("rel=\"next\""))
    } finally {
        connection.disconnect()
    }
}

internal fun downloadRoutes(apk: String) = listOf("Cloudflare R2" to apk)

internal fun reachableApk(url: String): Boolean = runCatching {
    val connection = connect(url)
    try {
        connection.requestMethod = "HEAD"
        connection.responseCode == 200 &&
            !connection.contentType.orEmpty().startsWith("text/", ignoreCase = true)
    } finally {
        connection.disconnect()
    }
}.getOrDefault(false)
