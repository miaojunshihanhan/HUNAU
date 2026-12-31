package com.campusbox.hunau.feature.electricity

import com.campusbox.hunau.shared.campuscard.Dkyw

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class ElectricityTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = mock(ElectricityApi::class.java)
    private val store = mock(RoomStore::class.java)
    private val room = Meter("园区", "一栋", "001", "101", "rt")
    private lateinit var model: ElectricityModel

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        `when`(store.load()).thenReturn(room)
        `when`(api.areas()).thenReturn(listOf("园区空调", "园区照明"))
        `when`(api.balance(room)).thenReturn("15.00")
        model = ElectricityModel(api, store, dispatcher)
        dispatcher.scheduler.runCurrent()
        assertEquals("15.00", model.balance)
        model.amount = "10"
    }

    @After fun teardown() = Dispatchers.resetMain()

    @Test fun referenceCiphertext() {
        val encrypted = "xKtsJFyY99vjKhmwbXB6oVZ0mKb/yrgtXqcvtQGJbv3Zd/z6LSRhj0CPEIjoze7X4D6uAl66kcp7s8mU"
        assertTrue(Dkyw.decrypt(encrypted).contains("余额不足"))
        assertEquals(room.label, Dkyw.decrypt(Dkyw.encrypt(room.label)))
    }

    @Test fun groupedCampusAndSwitchToOtherMeter() {
        val light = room.copy(area = "园区照明")
        val air = room.copy(area = "园区空调", id = "302", type = "yk")
        `when`(api.balance(light)).thenReturn("18")
        `when`(api.rooms(air.area, room.building)).thenReturn(listOf(air))
        `when`(api.balance(air)).thenReturn("32")
        model.select("")
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("园区"), model.choices)
        model.selectCampus("园区")
        dispatcher.scheduler.runCurrent()
        assertEquals(light.area, model.area)
        model.select(light.area, light.building, light)
        dispatcher.scheduler.runCurrent()
        model.switchMeter(air.area)
        dispatcher.scheduler.runCurrent()
        assertEquals(air, model.room)
        assertEquals("32", model.balance)
        verify(store).save(air)
        model.amount = "10"
        model.confirming = true
        model.pay()
        dispatcher.scheduler.runCurrent()
        verify(api).recharge(air, 10)
    }

    @Test fun canceledOrInvalidAmount() {
        model.pay()
        model.confirming = true
        model.amount = "0.5"
        model.pay()
        dispatcher.scheduler.runCurrent()
        verify(api, never()).recharge(room, 10)
        verifyNoMoreInteractions(ignoreStubs(api)[0])
    }

    @Test fun duplicateConfirmAndRefreshFailure() {
        `when`(api.balance(room)).thenThrow(IllegalStateException("会话已过期"))
        model.confirming = true
        model.pay()
        model.pay()
        dispatcher.scheduler.runCurrent()
        verify(api).recharge(room, 10)
        assertTrue("message was: ${model.message}", model.message.contains("充值成功，余额刷新失败"))
    }

    @Test fun timeoutAndInsufficientFunds() {
        doThrow(IllegalStateException("充值结果待核实，请刷新余额"), IllegalStateException("余额不足"))
            .`when`(api).recharge(room, 10)
        model.confirming = true
        model.pay()
        dispatcher.scheduler.runCurrent()
        assertTrue(model.message.contains("待核实"))
        model.refresh()
        dispatcher.scheduler.runCurrent()
        verify(api).recharge(room, 10)
        model.confirming = true
        model.pay()
        dispatcher.scheduler.runCurrent()
        assertEquals("余额不足", model.message)
        verify(api, times(2)).recharge(room, 10)
    }

    @Test fun electricityRequiresSerialInput() {
        assertEquals("123", electricityCardSerial("<input id='idserial' value='123'>"))
        for (html in listOf("<p>服务暂停</p>", "<input name='idserial' value=' '>")) {
            val error = runCatching { electricityCardSerial(html) }.exceptionOrNull()
            assertEquals("无法读取校园卡，请检查当前是否处于可充值时段", error?.message)
        }
    }
}
