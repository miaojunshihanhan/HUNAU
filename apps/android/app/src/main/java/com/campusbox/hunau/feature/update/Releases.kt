package com.campusbox.hunau.feature.update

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

internal fun parseRelease(data: JSONObject): Release {
    val assets = data.getJSONArray("assets")
    val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
        .filter { it.getString("name").endsWith(".apk", true) }
    val asset = apks.firstOrNull { it.getString("name").matches(Regex("HUNAU-release-ver[0-9]+(?:\\.[0-9]+)*\\.apk", RegexOption.IGNORE_CASE)) }
        ?: apks.firstOrNull { it.getString("name").contains("universal", true) }
        ?: apks.firstOrNull { it.getString("name") == "app-release.apk" }
        ?: apks.singleOrNull()?.takeUnless {
            Regex("arm|x86|mips", RegexOption.IGNORE_CASE).containsMatchIn(it.getString("name"))
        }
    // GitHub supplies the asset name and release notes. The APK itself is downloaded from R2.
    val url = asset?.optString("name")
        ?.takeIf { it.endsWith(".apk", ignoreCase = true) }
        ?.let { "$R2_PUBLIC_BASE_URL/$R2_OBJECT_PREFIX/$it" }
    return Release(data.getString("tag_name"), data.optString("body"), url)
}

private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 3500
    readTimeout = 4500
}

internal fun latestRelease(): Release? {
    val connection = connect("https://api.github.com/repos/miaojunshihanhan/HUNAU/releases/latest")
    try {
        if (connection.responseCode == 404) return null
        return connection.inputStream.bufferedReader().use { parseRelease(JSONObject(it.readText())) }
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
