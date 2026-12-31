package com.campusbox.hunau.feature.transactions

import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP
import java.time.LocalDate

internal val types = linkedMapOf("-1" to "全部", "1" to "全部消费", "2" to "充值",
    "water" to "热水消费", "power" to "电费缴费", "food" to "食品消费", "3" to "补助", "4" to "转账")
internal val categories = listOf("food", "water", "power", "other")
internal fun labelFor(id: String) = if (id == "other") "其他消费" else types[id].orEmpty()
internal data class Trade(val merchant: String, val amount: String, val time: String, val type: String)

private val building = Regex("""(?:丰泽?|东湖?|芷兰?|金岸?|研究生|宿舍|学生)?(?:公寓)?[0-9一二三四五六七八九十]+[A-Za-z东西南北]?(?:号?栋|号楼)|(?:丰泽|东湖|芷兰|金岸|研究生)公寓\d+""")
private fun category(name: String) = when {
    "无锡瑞泰缴费" in name -> "power"
    "食堂" in name -> "food"
    building.containsMatchIn(name) -> "water"
    else -> "other"
}

internal class TradeStats(rows: List<Trade>, begin: String, end: String) {
    private val groups = mutableMapOf<String, MutableList<Trade>>()
    private val totals = mutableMapOf<String, BigDecimal>()
    private val counts = mutableMapOf<String, Int>()
    fun records(id: String): List<Trade> = groups[id].orEmpty()
    fun sum(id: String) = totals[id] ?: BigDecimal.ZERO
    val winner: String?
    val daily: BigDecimal

    init {
        for (row in rows) {
            val value = row.amount.trim().replace("￥", "").replace("¥", "").replace(",", "").trim().toBigDecimalOrNull()
            val name = row.merchant.filterNot(Char::isWhitespace)
            val group = category(name)
            val kind = when {
                ("微信支付" in name || "支付宝支付" in name) && "充值" in name -> "2"
                row.type.length == 1 && row.type[0] in '1'..'4' -> row.type
                "转账" in name -> "4"
                "补助" in name -> "3"
                "充值" in name && group == "other" -> "2"
                group != "other" || value?.signum() == -1 -> "1"
                else -> ""
            }
            val trade = if (row.type == kind) row else row.copy(type = kind)
            groups.getOrPut("-1") { mutableListOf() }.add(trade)
            if (kind.isEmpty()) continue
            groups.getOrPut(kind) { mutableListOf() }.add(trade)
            if (kind == "1") groups.getOrPut(group) { mutableListOf() }.add(trade)
            if (value == null) continue
            if (kind == "1" && value.signum() < 0) {
                totals[group] = sum(group) - value
                totals[kind] = sum(kind) - value
                counts[group] = (counts[group] ?: 0) + 1
            } else if (kind == "2") totals[kind] = sum(kind) + value
        }
        winner = categories.filter { it != "other" && sum(it).signum() > 0 }
            .maxWithOrNull(compareBy<String> { sum(it) }.thenBy { counts[it] ?: 0 })
        val days = LocalDate.parse(end).toEpochDay() - LocalDate.parse(begin).toEpochDay() + 1
        daily = sum("1").divide(days.toBigDecimal(), 2, HALF_UP)
    }
}
