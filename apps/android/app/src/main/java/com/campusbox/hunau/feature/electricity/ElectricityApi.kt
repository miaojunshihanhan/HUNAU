package com.campusbox.hunau.feature.electricity

import com.campusbox.hunau.app.*
import com.campusbox.hunau.shared.campuscard.loadCardHome
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import org.jsoup.Jsoup
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal object Dkyw {
    private val random = SecureRandom()
    private const val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    private fun cipher(mode: Int, key: String) = Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
        init(mode, SecretKeySpec(key.toByteArray(), "AES"))
    }

    fun encrypt(data: String, key: String = (1..16).map { chars[random.nextInt(chars.length)] }.joinToString("")): String {
        val prefix = (key.drop(10) + key.take(10)).reversed()
        return prefix + Base64.getEncoder().encodeToString(cipher(Cipher.ENCRYPT_MODE, key).doFinal(data.toByteArray()))
    }

    fun decrypt(value: String): String {
        val prefix = value.take(16).reversed()
        val key = prefix.drop(6) + prefix.take(6)
        return cipher(Cipher.DECRYPT_MODE, key).doFinal(Base64.getDecoder().decode(value.drop(16))).decodeToString()
    }

    fun response(raw: String): Any {
        var value = JSONTokener(raw).nextValue()
        if (value is String) value = JSONTokener(value.replace("&quot;", "\"")).nextValue()
        if (value is JSONObject && value.has("datajson")) value = JSONTokener(decrypt(value.getString("datajson"))).nextValue()
        return value
    }
}

internal fun electricityCardSerial(html: String): String {
    val serial = Jsoup.parse(html).selectFirst("input#idserial, input[name=idserial]")?.attr("value")
    check(!serial.isNullOrBlank()) { "无法读取校园卡，请检查当前是否处于可充值时段" }
    return serial
}

internal data class Meter(val area: String, val building: String, val id: String, val name: String, val type: String) {
    fun fields() = JSONObject().put("schoolid", area).put("buildingid", building).put("roomid", id)
        .put("factorycode", "E013").put("mertype", type)
    val label get() = listOf(area, building, name).joinToString(" · ")
}

private fun JSONObject.field(vararg keys: String) = keys.firstNotNullOfOrNull {
    if (isNull(it)) null else optString(it).takeIf(String::isNotBlank)
}

internal class CardPayClient(private val session: CampusSession) {
     private val client = appHttpClientBuilder(session).cookieJar(session).retryOnConnectionFailure(false).followRedirects(false).build()
    val entry by lazy { loadCardHome(session) }
    val home get() = entry.first
    val openId get() = requireNotNull(home.queryParameter("openid"))
    fun url(path: String) = requireNotNull(home.resolve(path)).newBuilder().addQueryParameter("openid", openId)

    fun post(path: String, fields: JSONObject, referer: HttpUrl? = null): Any {
        val body = JSONObject().put("datajson", Dkyw.encrypt(fields.toString())).toString()
            .toRequestBody("application/json".toMediaType())
        // A one-shot body also prevents OkHttp's HTTP follow-up machinery from replaying a trade.
        val once = object : RequestBody() {
            override fun isOneShot() = true
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun writeTo(sink: okio.BufferedSink) = body.writeTo(sink)
        }
        val request = Request.Builder().url(url(path).addQueryParameter("connect_redirect", "1").build())
            .apply { referer?.let { header("Referer", it.toString()) } }
            .header("X-Requested-With", "XMLHttpRequest").post(once).build()
        return client.newCall(request).execute().use {
            if (!it.isSuccessful) throw ServiceHttpError(it.code)
            Dkyw.response(requireNotNull(it.body).string())
        }
    }

}

internal class ElectricityApi(private val session: CampusSession) {
    private val cardPay = CardPayClient(session)
    private val home get() = cardPay.home
    private val openId get() = cardPay.openId
    private fun url(path: String) = cardPay.url(path)
    private fun post(path: String, fields: JSONObject) = cardPay.post(path, fields)

    private fun checkResult(value: Any) {
        if (value is JSONObject && (value.optString("success") == "false" ||
                (value.has("code") && value.optString("code") != "0" && value.optString("success") != "true"))) {
            error(value.field("message", "msg") ?: "校园卡服务拒绝请求")
        }
    }

    private fun rows(path: String, key: String, fields: JSONObject): List<JSONObject> {
        val data = post("/channel/" + path, fields.put("factorycode", "E013"))
        checkResult(data)
        val obj = data as? JSONObject
        val nested = obj?.optJSONObject("resultData")
        val list = data as? JSONArray ?: nested?.optJSONArray(key) ?: nested?.optJSONArray(key.lowercase())
            ?: obj?.optJSONArray("resultData") ?: obj?.optJSONArray("data") ?: error("未获取到宿舍列表")
        return (0 until list.length()).map(list::getJSONObject)
    }

    fun areas() = rows("getXiaoQuList", "schoolList", JSONObject()).mapNotNull { it.field("xiaoqu","schoolname","schoolid","name","id") }
    fun buildings(area: String) = rows("queryBuildingList", "buildingList", JSONObject().put("schoolid", area))
        .mapNotNull { it.field("buildingname","buildname","buildingid","buildid","name","id") }
    fun rooms(area: String, building: String) = rows("queryRoomList", "roomList", JSONObject().put("schoolid", area).put("buildingid", building))
        .mapNotNull {
            val name = it.field("roomname","roomid","name","id") ?: return@mapNotNull null
            Meter(area, building, it.field("roomid","id") ?: name, name, it.field("mertype") ?: "yk")
        }

    fun balance(room: Meter): String {
        val value = post("/channel/queryEleAccDetail", room.fields())
        checkResult(value)
        val data = value as JSONObject
        return (data.optJSONObject("resultData") ?: data).field("eledetail","balance","elebalance","syje","ye","remainElec","remainelec","restmoney","elec_balance")
            ?: error("未获取到余额")
    }

    fun recharge(room: Meter, amount: Int) {
        require(amount > 0)
        val card = url("/cardpay/openCardPay").addQueryParameter("displayflag","1").addQueryParameter("id","28").build()
        val (final, html) = session.page(card, referer = home)
        check(final.host == home.host) { "校园卡会话已过期，请重新登录" }
        val serial = electricityCardSerial(html)
        val ele = room.fields().apply { remove("mertype") }
        checkResult(post("/myaccount/userlastbind", JSONObject().put("idserial", serial).put("eleinfo", ele)
            .put("payinfo", JSONObject().put("elepayWay","2"))))
        val trade = room.fields().put("openid", openId).put("idserial", serial).put("payWay","2").put("payamt", amount.toString())
        val result = try { post("/elepay/createPreThirdTrade", trade) as? JSONObject }
            catch (e: Exception) { throw IllegalStateException("充值结果待核实，请刷新余额", e) }
        if (result != null) checkResult(result)
        check(result != null && (result.optString("success") == "true" || result.optString("code") == "0")) { "充值结果待核实，请刷新余额" }
    }
}
