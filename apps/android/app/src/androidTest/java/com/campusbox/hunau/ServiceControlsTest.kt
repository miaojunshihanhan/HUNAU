package com.campusbox.hunau

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.feature.profile.DockSortList
import com.campusbox.hunau.feature.water.DeviceNumberInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ServiceControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reorderAcrossTwoRowsAndReverseWithoutLifting() {
        var order by mutableStateOf(listOf("门禁码", "课表", "用水服务"))
        compose.setContent {
            Box(Modifier.width(300.dp).testTag("list")) {
                DockSortList(order, order) { order = it }
            }
        }
        val list = compose.onNodeWithTag("list")
        list.performTouchInput {
            down(Offset(centerX, height / 6f))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(Offset(centerX, height / 6f))
            moveTo(Offset(centerX, height * 5 / 6f))
        }
        compose.runOnIdle { assertEquals("门禁码", order.last()) }
        list.performTouchInput { moveTo(center); up() }
        compose.runOnIdle { assertEquals(listOf("课表", "门禁码", "用水服务"), order) }
    }

    @Test fun deviceCodeKeepsLeadingZerosAndAcceptsDeviceSelection() {
        var value by mutableStateOf("")
        var enabled by mutableStateOf(false)
        compose.setContent {
            Box(Modifier.width(320.dp)) { DeviceNumberInput(value, { value = it }, enabled) }
        }
        val field = compose.onNodeWithContentDescription("六位设备编号")
        field.assertIsNotEnabled()
        compose.runOnIdle { enabled = true }
        field.assertIsNotFocused().performClick().assertIsFocused().performTextInput("001234")
        field.assertIsNotFocused()
        compose.runOnIdle { assertEquals("001234", value); value = "000321" }
        field.assertTextEquals("000321")
    }
}
