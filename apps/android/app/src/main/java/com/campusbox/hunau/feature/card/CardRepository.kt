package com.campusbox.hunau.feature.card

import com.campusbox.hunau.core.session.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.jsoup.Jsoup
import androidx.core.text.HtmlCompat
import android.util.Base64
import android.util.Log
import com.campusbox.hunau.shared.campuscard.loadCardHome

private const val TAG = "PaymentScreen"

internal data class VirtualCard(val bitmap: Bitmap, val holder: CardHolder)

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


internal fun fetchCard(session: CampusSession): VirtualCard {
    repeat(2) {
        try {
            val (url, html) = loadCardHome(session)
            val href = Jsoup.parse(html).select("a[href]").firstOrNull { it.attr("href").contains("openVirtualcard",true) }?.attr("href")
                ?: error("未找到虚拟卡入口")
            val target = requireNotNull(url.resolve(href))
            require(target.host == CARD)
            val (final, content) = session.page(target,referer=url)
            if (final.host != CARD || !final.encodedPath.contains("openVirtualcard",true)) throw SessionExpired()
            val image = Jsoup.parse(content).selectFirst("img#qrcode")?.attr("src") ?: error("缺少二维码")
            require(image.startsWith("data:image/png;base64,"))
            val bytes = Base64.decode(image.substringAfter(','),Base64.DEFAULT)
            val holder = parseCardHolder(content,"虚拟卡")
            val homeHolder = parseCardHolder(html,"主页")
            val number = holder.studentNumber ?: homeHolder.studentNumber
            if (number != null && number != session.account) throw SessionExpired()
            return VirtualCard(requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size)),CardHolder(holder.name ?: homeHolder.name, number ?: session.account))
        } catch (expired: SessionExpired) {
            session.home = null
            if (it == 1) throw expired
        }
    }
    throw SessionExpired()
}
