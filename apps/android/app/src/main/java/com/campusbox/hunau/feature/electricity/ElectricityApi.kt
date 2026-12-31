package com.campusbox.hunau.feature.electricity

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.shared.campuscard.CardPayClient
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import org.jsoup.Jsoup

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
