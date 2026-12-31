package com.campusbox.hunau.feature.recharge

import com.campusbox.hunau.ui.rechargeYuan
import org.junit.Assert.*
import org.junit.Test

class RechargeTest {
    @Test fun alipayChecksExactIncreaseOnSameCard() {
        val card = RechargeCard("李", "123", "0.10")
        val check = AlipayBalanceCheck(card, 10)
        assertTrue(check.matches(card.copy(balance = "10.10")))
        assertFalse(check.matches(card))
        assertFalse(check.matches(card.copy(balance = "10.11")))
        assertFalse(check.matches(card.copy(serial = "234", balance = "10.10")))
        assertFalse(check.matches(card.copy(balance = null)))
    }

    @Test fun wholeYuanOnly() {
        assertEquals(10, rechargeYuan("10"))
        listOf("", "0", "-1", "+2", "1.5", "2147483648", " 12").forEach { assertNull(rechargeYuan(it)) }
    }

    @Test fun zeroBalanceWinsOverHomeFallback() {
        val html = """<input name="idserial" value="123"><input id="username" value="小李"><p>余额：<span>0.00</span></p>"""
        assertEquals(RechargeCard("小李", "123", "0.00"), readRechargeCard(html, "余额：20.00"))
        assertEquals("20.00", readRechargeCard("<p class=bdb>小李：123</p>", "余额：20.00").balance)
    }

    @Test fun paymentStatusRequiresEvidence() {
        assertEquals(PayStatus.Success, wxStatus("/paySuccess", ""))
        assertEquals(PayStatus.Pending, wxStatus("/", "微信支付订单查询中"))
        assertEquals(PayStatus.Failed, wxStatus("/", "<p id=message>已取消</p>"))
        assertEquals(PayStatus.Pending, wxStatus("/", "<script>支付成功</script>"))
    }

    @Test fun formPreservesSignature() {
        val form = """<form action="https://openapi.alipay.com/gateway.do"><input name="sign" value="a+b&amp;c"></form>"""
        assertEquals("sign=a%2Bb%26c", alipayCheckout(form).postBody)
    }
}
