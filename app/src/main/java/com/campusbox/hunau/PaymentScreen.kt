package com.campusbox.hunau

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy

private const val TAG = "PaymentScreen"

private const val CARD_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 16; PLC110 Build/BP2A.250605.015; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.7827.91 Mobile Safari/537.36 " +
            "(schild:00000000000000000000000000000000) (device:PLC110) Language/zh_CN " +
            "com.chaoxing.mobile/ChaoXingStudy_3_6.7.2_android_phone_10936_311 " +
            "(@Kalimdor)_00000000000000000000000000000000"

private const val BASE_URL = "https://fin-serv.hunau.edu.cn"

private const val HOME_PATH = "/home/openHomePage"

private val virtualCardHrefRegex =
    Regex("""<a\s+href="([^"]+openVirtualcard[^"]+)"""", RegexOption.IGNORE_CASE)

private val inlinePng = Regex(
    """data:image/png;base64,([A-Za-z0-9+/=\s]+)(?=["'])""",
    RegexOption.IGNORE_CASE
)

/**
 * @brief 从校园卡主页解析虚拟卡页面地址
 * @param openId 校园账号的 openid
 * @return 虚拟卡页面的完整 URL
 */
private fun resolveVirtualCardUrl(openId: String): String {
    val homeUri = Uri.parse("$BASE_URL$HOME_PATH").buildUpon()
        .appendQueryParameter("openid", openId)
        .build()

    Log.d(TAG, "请求主页URL: $homeUri")

    val homeConnection = URL(homeUri.toString()).openConnection() as HttpURLConnection
    val homeHtml: String
    try {
        homeConnection.requestMethod = "GET"
        homeConnection.setRequestProperty("User-Agent", CARD_USER_AGENT)
        homeConnection.setRequestProperty(
            "Accept",
            "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8"
        )
        homeConnection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        homeConnection.setRequestProperty("Connection", "keep-alive")
        homeConnection.setRequestProperty("Upgrade-Insecure-Requests", "1")
        homeConnection.connectTimeout = 10000
        homeConnection.readTimeout = 15000
        homeConnection.useCaches = false
        homeConnection.instanceFollowRedirects = false

        val homeStatus = homeConnection.responseCode
        check(homeStatus !in 300..399) { "主页返回跳转（HTTP $homeStatus）。" }
        check(homeStatus in 200..299) { "主页返回 HTTP $homeStatus。" }

        homeHtml = homeConnection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        Log.d(TAG, "主页请求成功，内容长度: ${homeHtml.length}")
    } finally {
        homeConnection.disconnect()
    }

    val match = virtualCardHrefRegex.find(homeHtml)
        ?: error("主页中未找到付款码按钮链接（openVirtualcard）。")

    val relativeUrl = match.groupValues[1]
    Log.d(TAG, "解析到付款码链接: $relativeUrl")

    return if (relativeUrl.startsWith("http://", ignoreCase = true) ||
        relativeUrl.startsWith("https://", ignoreCase = true)
    ) {
        relativeUrl
    } else {
        BASE_URL + relativeUrl
    }
}

/**
 * @brief 获取虚拟卡页面并解码二维码图片
 * @param openId 校园账号的 openid
 * @return 解码后的二维码位图
 */
private fun fetchCard(openId: String): Bitmap {
    CookieHandler.setDefault(CookieManager(null, CookiePolicy.ACCEPT_ALL))
    val resolvedUrl = resolveVirtualCardUrl(openId)

    val endpoint = Uri.parse(resolvedUrl.replace("&amp;", "&"))

    Log.d(TAG, "请求付款码页面URL: $endpoint")

    val connection = URL(endpoint.toString()).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", CARD_USER_AGENT)
        connection.setRequestProperty(
            "Accept",
            "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8"
        )
        connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        connection.setRequestProperty("Connection", "keep-alive")
        connection.setRequestProperty("Upgrade-Insecure-Requests", "1")
        connection.setRequestProperty(
            "Referer",
            Uri.parse("$BASE_URL$HOME_PATH").buildUpon()
                .appendQueryParameter("openid", openId)
                .build()
                .toString()
        )
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.useCaches = false
        connection.instanceFollowRedirects = false

        val status = connection.responseCode
        if (status in 300..399) {
            val location = connection.getHeaderField("Location")
            Log.e(TAG, "302 跳转到: $location")
            error("服务器返回跳转（HTTP $status），目标: $location")
        }

        val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        Log.d(TAG, "请求成功，响应长度: ${payload.length}")

        val body = checkNotNull(inlinePng.find(payload)?.groupValues?.get(1)) {
            "页面中没有找到内嵌的 PNG 图片。"
        }
        val bytes = Base64.decode(body, Base64.DEFAULT)
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) {
            "页面中的 PNG 图片解码失败。"
        }
    } finally {
        connection.disconnect()
    }
}

/**
 * @brief 显示校园卡二维码和更换链接的入口
 * @param openId 用于获取二维码的账号标识
 * @param onChangeLink 点击更换链接时调用的回调
 * @return 无
 */
@Composable
internal fun PaymentScreen(openId: String, onChangeLink: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var bitmap by remember(openId, attempt) { mutableStateOf<Bitmap?>(null) }
    var error by remember(openId, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(openId, attempt) {
        try {
            bitmap = withContext(Dispatchers.IO) { fetchCard(openId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            error = e.message
        } catch (_: Exception) {
            error = "无法获取门禁码，请检查网络和链接后重试。"
        }
    }
    val current = bitmap
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CampusHeader("门禁码")
        Box(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f)
            .background(Color.White, MaterialTheme.shapes.small).padding(16.dp),
            contentAlignment = Alignment.Center) {
            when {
                current != null -> Image(current.asImageBitmap(), "门禁码", Modifier.fillMaxSize())
                error != null -> Text("门禁码加载失败", color = Color(0xFF953A32))
                else -> CircularProgressIndicator(color = Color(0xFF154D40))
            }
        }
        if (error != null) Text("请检查网络和门禁码链接后重试。", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { attempt++ }, enabled = current != null || error != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (error != null) "重新加载" else "刷新门禁码")
        }
        TextButton(onClick = onChangeLink) { Text("更换门禁码链接") }
    }
}
