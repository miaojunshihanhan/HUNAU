package com.campusbox.hunau.feature.transactions

import org.junit.Assert.*
import org.junit.Test

class TradeStatsTest {
    private fun trade(name: String, amount: String = "-10.00", type: String = "") = Trade(name, amount, "", type)
    private fun stats(vararg trades: Trade) = TradeStats(trades.toList(), "2026-12-01", "2026-12-01")
    private val meal = trade("芷兰3栋食堂")
    private val water = trade("丰3栋A")
    private val power = trade("无锡瑞泰缴费 金1栋")

    @Test fun classifyAndRank() {
        assertEquals("food", stats(meal).winner)
        assertEquals("water", stats(water).winner)
        assertEquals("power", stats(power).winner)
        assertEquals("food", stats(power, water, meal).winner)
        assertEquals("water", stats(meal, water.copy(amount = "-6"), water.copy(amount = "-4")).winner)
        assertEquals("power", stats(meal, water, power.copy(amount = "-11")).winner)
    }

    @Test fun paymentRechargesOverrideTransferAndExpense() {
        val data = stats(trade("微信支付转账充值", "25", "4"), trade("支付宝支付转账充值", "15", "1"),
            trade("转账", "-8", "4"), meal, power, water, trade("商店"))
        assertEquals(2, data.records("2").size)
        assertEquals("40", data.sum("2").toPlainString())
        assertEquals(1, data.records("4").size)
        assertEquals(4, data.records("1").size)
    }

    @Test fun ignoreNonExpenses() {
        assertNull(stats().winner)
        val data = stats(trade("商店"), trade("食堂", "+12"), trade("金岸2栋", "未知"),
            trade("食堂", "-50", "4"), trade("补助", "10"), trade("充值", "100"))
        assertNull(data.winner)
        assertEquals("10.00", data.sum("1").toPlainString())
        assertEquals("100", data.sum("2").toPlainString())
        assertEquals(1, data.records("other").size)
    }

    @Test fun inclusiveDatesAndDecimals() {
        val rows = listOf(meal.copy(amount = "-0.10"), water.copy(amount = "-0.20"))
        assertEquals("0.30", stats(*rows.toTypedArray()).daily.toPlainString())
        val data = TradeStats(rows, "2026-11-30", "2026-12-01")
        assertEquals("0.15", data.daily.toPlainString())
        assertEquals("water", data.winner)
    }

    @Test fun tenThousandRowsReuseGroups() {
        val data = TradeStats(List(10000) { if (it % 2 == 0) meal else water }, "2026-12-01", "2026-12-07")
        assertEquals(10000, data.records("-1").size)
        assertEquals(5000, data.records("food").size)
        assertSame(data.records("water"), data.records("water"))
        assertEquals("100000.00", data.sum("1").toPlainString())
        assertEquals("food", data.winner)
    }
}
