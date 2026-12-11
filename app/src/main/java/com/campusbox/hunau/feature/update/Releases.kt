package com.campusbox.hunau.feature.update

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal const val REPO = "https://github.com/miaojunshihanhan/HUNAU"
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
    val asset = apks.firstOrNull { it.getString("name").contains("universal", true) }
        ?: apks.firstOrNull { it.getString("name") == "app-release.apk" }
        ?: apks.singleOrNull()?.takeUnless {
            Regex("arm|x86|mips", RegexOption.IGNORE_CASE).containsMatchIn(it.getString("name"))
        }
    val url = asset?.optString("browser_download_url")?.takeIf { it.startsWith("$REPO/releases/download/") }
    return Release(data.getString("tag_name"), data.optString("body"), url)
}

private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 3500
    readTimeout = 4500
    setRequestProperty("User-Agent", "HUNAU-Android")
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

internal fun downloadRoutes(apk: String) = listOf(
    "ghfast.top", "gh-proxy.com", "ghproxy.net", "ghproxy.cc", "gh.api.99988866.xyz", "github.moeyy.xyz"
).map { it to "https://$it/$apk" } + ("GitHub 官方直链" to apk)

internal fun reachableApk(url: String): Boolean = runCatching {
    val connection = connect(url)
    try {
        connection.setRequestProperty("Range", "bytes=0-3")
        connection.responseCode in listOf(200, 206) && connection.inputStream.use {
            it.read() == 0x50 && it.read() == 0x4b && it.read() == 3 && it.read() == 4
        }
    } finally {
        connection.disconnect()
    }
}.getOrDefault(false)
