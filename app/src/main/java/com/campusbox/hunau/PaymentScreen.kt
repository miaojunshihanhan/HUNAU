package com.campusbox.hunau

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.core.text.HtmlCompat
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
import kotlinx.coroutines.delay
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

private data class CardHolder(val name: String?, val studentNumber: String?)
private data class CardEntry(val url: String, val holder: CardHolder)
private data class VirtualCard(val bitmap: Bitmap, val holder: CardHolder)

private val nameField = Regex("""姓\s*名\s*[:：]?\s*([\p{IsHan}·]{2,32})(?![\p{IsHan}·])""")
private val numberField = Regex("""学\s*号\s*[:：]?\s*([A-Za-z0-9-]{4,32})(?![A-Za-z0-9-])""")
private val holderParagraph = Regex(
    """<p\b[^>]*\sclass\s*=\s*["']bdb["'][^>]*>(.*?)</p\s*>""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val holderSummary = Regex("""^\s*([^：:\r\n]{1,40}?)\s*[:：]\s*([A-Za-z0-9-]{4,32})\s*余额\s*[:：]""")

/**
 * @brief 从页面可见文字中读取姓名和学号
 * @param html 校园卡主页或虚拟卡页面的 HTML
 * @param page 日志中的页面名称
 * @return 页面中识别到的持卡人信息
 */
private fun parseCardHolder(html: String, page: String): CardHolder {
    val paragraph = holderParagraph.find(html)?.groupValues?.get(1)
    if (paragraph != null) {
        val summary = HtmlCompat.fromHtml(paragraph, HtmlCompat.FROM_HTML_MODE_COMPACT)
            .toString().replace('\u00a0', ' ')
        val match = holderSummary.find(summary)
        if (match != null) {
            Log.d(TAG, "身份解析 $page 来源=p.bdb 姓名匹配=true 学号匹配=true")
            return CardHolder(match.groupValues[1].trim(), match.groupValues[2])
        }
    }
    val separated = html.replace(Regex("""(?i)</(?:td|th|span|label|div|p)>"""), " $0")
    val text = HtmlCompat.fromHtml(separated, HtmlCompat.FROM_HTML_MODE_COMPACT)
        .toString().replace(Regex("""[\p{Zs}\t]+"""), " ")
    val holder = CardHolder(nameField.find(text)?.groupValues?.get(1),
        numberField.find(text)?.groupValues?.get(1))
    Log.d(TAG, "身份解析 $page 可见文本长度=${text.length} " +
        "姓名标签=${Regex("""姓\s*名""").containsMatchIn(text)} 姓名匹配=${holder.name != null} " +
        "学号标签=${Regex("""学\s*号""").containsMatchIn(text)} 学号匹配=${holder.studentNumber != null}")
    return holder
}

/**
 * @brief 从校园卡主页解析虚拟卡页面地址
 * @param openId 校园账号的 openid
 * @return 虚拟卡入口地址和主页中的持卡人信息
 */
private fun resolveVirtualCardUrl(openId: String): CardEntry {
    val homeUri = Uri.parse("$BASE_URL$HOME_PATH").buildUpon()
        .appendQueryParameter("openid", openId)
        .build()

    Log.d(TAG, "开始请求主页")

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
    Log.d(TAG, "已找到付款码入口")

    val url = if (relativeUrl.startsWith("http://", ignoreCase = true) ||
        relativeUrl.startsWith("https://", ignoreCase = true)
    ) {
        relativeUrl
    } else {
        BASE_URL + relativeUrl
    }
    return CardEntry(url, parseCardHolder(homeHtml, "主页"))
}

/**
 * @brief 获取虚拟卡页面并解码二维码图片
 * @param openId 校园账号的 openid
 * @return 解码后的二维码及持卡人信息
 */
private fun fetchCard(openId: String): VirtualCard {
    CookieHandler.setDefault(CookieManager(null, CookiePolicy.ACCEPT_ALL))
    val resolvedUrl = resolveVirtualCardUrl(openId)

    val endpoint = Uri.parse(resolvedUrl.url.replace("&amp;", "&"))

    Log.d(TAG, "开始请求付款码页")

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
            Log.w(TAG, "付款码页跳转 HTTP $status")
            error("服务器返回跳转（HTTP $status）")
        }

        val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        Log.d(TAG, "请求成功，响应长度: ${payload.length}")
        val holder = parseCardHolder(payload, "付款码页")

        val body = checkNotNull(inlinePng.find(payload)?.groupValues?.get(1)) {
            "页面中没有找到内嵌的 PNG 图片。"
        }
        val bytes = Base64.decode(body, Base64.DEFAULT)
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) {
            "页面中的 PNG 图片解码失败。"
        }
        return VirtualCard(bitmap, CardHolder(holder.name ?: resolvedUrl.holder.name,
            holder.studentNumber ?: resolvedUrl.holder.studentNumber))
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
internal fun PaymentScreen(openId: String, visible: Boolean, onChangeLink: () -> Unit) {
    var attempt by remember(openId) { mutableIntStateOf(0) }
    var expiresAt by remember(openId, attempt) { mutableLongStateOf(0L) }
    var card by remember(openId, attempt) { mutableStateOf<VirtualCard?>(null) }
    var error by remember(openId, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(visible, expiresAt, openId) {
        if (visible) {
            if (attempt == 0) attempt++
            else if (expiresAt != 0L) {
                delay(expiresAt - SystemClock.elapsedRealtime())
                attempt++
            }
        }
    }
    LaunchedEffect(openId, attempt) {
        if (attempt == 0) return@LaunchedEffect
        try {
            val loaded = withContext(Dispatchers.IO) { fetchCard(openId) }
            card = loaded
            expiresAt = SystemClock.elapsedRealtime() + 60_000L
            Log.d(TAG, "页头数据 姓名=${loaded.holder.name != null} 学号=${loaded.holder.studentNumber != null}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Log.w(TAG, "门禁码加载失败：${e.javaClass.simpleName}")
            error = e.message
        } catch (e: Exception) {
            Log.w(TAG, "门禁码加载失败：${e.javaClass.simpleName}")
            error = "无法获取门禁码，请检查网络和链接后重试。"
        }
    }
    if (!visible) return
    val current = card?.takeIf { SystemClock.elapsedRealtime() < expiresAt }?.bitmap
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 24.dp, bottom = CampusTabsClearance + 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CampusHeader("门禁码", card?.holder?.name, card?.holder?.studentNumber)
        Box(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f)
            .campusGlass().padding(8.dp).background(Color.White, MaterialTheme.shapes.small).padding(16.dp),
            contentAlignment = Alignment.Center) {
            when {
                current != null -> Image(current.asImageBitmap(), "门禁码", Modifier.fillMaxSize())
                error != null -> Text("门禁码加载失败", color = Color(0xFF953A32))
                else -> CircularProgressIndicator(color = Color(0xFF154D40))
            }
        }
        if (error != null) Text("请检查网络和门禁码链接后重试。", style = MaterialTheme.typography.bodyMedium)
        Button(colors = glassButtonColors(), onClick = { attempt++ }, enabled = current != null || error != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).campusGlass(48.dp)) {
            Text(if (error != null) "重新加载" else "刷新门禁码")
        }
        TextButton(onClick = onChangeLink) { Text("更换门禁码链接") }
    }
}
