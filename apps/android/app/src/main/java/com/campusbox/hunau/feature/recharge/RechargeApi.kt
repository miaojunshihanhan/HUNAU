package com.campusbox.hunau.feature.recharge

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.shared.campuscard.CardPayClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLDecoder

internal data class RechargeCard(val name: String, val serial: String, val balance: String?)
internal enum class PayMethod(val label: String, val code: String) {
    WeChat("微信支付", "1"), Alipay("支付宝", "4")
}
internal data class WxOrder(val number: String, val returnUrl: String)
internal data class Checkout(val url: String, val postBody: String? = null, val order: WxOrder? = null)
internal enum class PayStatus { Pending, Success, Failed }

internal fun readRechargeCard(html: String, home: String): RechargeCard {
    val page = Jsoup.parse(html)
    fun field(key: String) = page.selectFirst("input#$key, input[name=$key]")?.attr("value")?.trim()?.takeIf { it.isNotEmpty() }
    val summary = Regex("""([^：:\s]+)\s*[：:]\s*([0-9]+)""").find(page.select("p.bdb").text())
    val serial = field("idserial") ?: summary?.groupValues?.get(2) ?: throw CampusException("未获取到校园卡信息，请刷新")
    val name = field("username") ?: summary?.groupValues?.get(1).orEmpty()
    val pattern = Regex("""余额[\s：:¥￥]*([0-9]+(?:\.[0-9]+)?)""")
    val balance = pattern.find(page.text()) ?: pattern.find(Jsoup.parse(home).text())
    return RechargeCard(name, serial, balance?.groupValues?.get(1))
}

internal fun alipayCheckout(html: String): Checkout {
    val form = requireNotNull(Jsoup.parse(html).selectFirst("form[action]"))
    val action = form.attr("action").toHttpUrl()
    require(action.isHttps && action.port == 443 && action.host.endsWith(".alipay.com"))
    val body = form.select("input[name]:not([disabled])").joinToString("&") {
        encode(it.attr("name")) + "=" + encode(it.attr("value"))
    }
    require(body.isNotBlank())
    return Checkout(action.toString(), body)
}

internal fun wxStatus(path: String, html: String): PayStatus {
    val page = Jsoup.parse(html)
    val text = page.text()
    return when {
        "paySuccess" in path -> PayStatus.Success
        "微信支付订单查询中" in text || "icon-wait.png" in html -> PayStatus.Pending
        "失败原因" in text || page.select("#message").text().contains(Regex("失败|取消|已关闭|超时")) -> PayStatus.Failed
        "static.css" !in html && Regex("^(支付成功|充值成功)[！!。]?$").matches(
            page.selectFirst("#message")?.text() ?: page.body().text()
        ) -> PayStatus.Success
        else -> PayStatus.Pending
    }
}

internal class RechargeApi(private val session: CampusSession) {
    private var client = CardPayClient(session)
    private fun cardPage() = client.url("/cardpay/openCardPay")
        .addQueryParameter("displayflag", "1").addQueryParameter("id", "28").build()

    fun info(): RechargeCard {
        repeat(2) { attempt ->
            try {
                client = CardPayClient(session)
                val (url, html) = session.page(cardPage(), referer = client.home)
                if (url.host != CARD || "登录已过期" in html || "会话已过期" in html) throw SessionExpired()
                return readRechargeCard(html, client.entry.second)
            } catch (e: SessionExpired) {
                if (attempt == 1) throw e
                session.home = null
            }
        }
        throw SessionExpired()
    }

    fun create(card: RechargeCard, yuan: Int, method: PayMethod): Checkout {
        require(yuan > 0)
        val referer = cardPage()
        val binding = JSONObject().put("idserial", card.serial)
            .put("payinfo", JSONObject().put("cardpayWay", method.code))
        try {
            client.post("/myaccount/userlastbind", binding, referer)
        } catch (_: java.io.IOException) {
            // Saving the preferred method is optional.
        }
        val wx = method == PayMethod.WeChat
        val payload = JSONObject().put("txamt", yuan.toString()).put("payWay", method.code)
            .put("openid", client.openId).put("idserial", card.serial)
        if (wx) payload.put("tradetype", "WAP")
        val path = if (wx) "/wxpay/transferFromWx2Card" else "/alipay/transferFromAlipay2Card"
        val response = client.post(path, payload, referer) as JSONObject
        if (response.optString("success") == "false") {
            val reason = response.optString("message").ifBlank { response.optString("msg") }
            if (Regex("会话失效|登录过期|重新登录|未登录").containsMatchIn(reason)) throw SessionExpired()
            throw CampusException(reason.ifBlank { "校园卡服务拒绝了充值请求" })
        }
        check(response.optString("success") == "true")
        val data = response.getJSONObject("resultData")
        if (!wx) return alipayCheckout(data.getString("htmlpost"))
        val url = data.getString("mweb_url").toHttpUrl()
        require(url.isHttps && url.host in setOf("wx.tenpay.com", "payapp.weixin.qq.com"))
        val target = URLDecoder.decode(data.optString("returnurl"), "UTF-8").replaceFirst("http://", "https://")
        return Checkout(url.toString(), order = WxOrder(data.getString("partnerjourno"), target))
    }

    fun status(order: WxOrder): PayStatus {
        val query = client.url("/wxpay/queryWxWapPayStatus").addQueryParameter("partnerjourno", order.number)
            .addQueryParameter("returnurl", order.returnUrl).build()
        val (url, html) = session.page(query, referer = cardPage())
        return if (url.host == CARD) wxStatus(url.encodedPath, html) else PayStatus.Pending
    }
}
