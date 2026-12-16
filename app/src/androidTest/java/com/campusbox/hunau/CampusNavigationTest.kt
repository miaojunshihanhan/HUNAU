package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import com.campusbox.hunau.navigation.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CampusNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pageEntryReturnsToSourceAndRepeatedDockSelectionDoesNotStack() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Destination.Card.route) {
                composable(Destination.Card.route) {
                    Button(onClick = { nav.openPage(Destination.Timetable) }) { Text("打开课表") }
                }
                composable("more/timetable") { Text("课程安排") }
                composable(Destination.Timetable.route) { Text("底栏课表") }
            }
        }
        compose.onNodeWithText("打开课表").performClick()
        compose.onNodeWithText("课程安排").assertIsDisplayed()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.onNodeWithText("打开课表").assertIsDisplayed()
        compose.runOnIdle {
            nav.selectTab(Destination.Timetable)
            nav.selectTab(Destination.Timetable)
            assertNull(nav.previousBackStackEntry)
            assertEquals(Destination.Timetable.route, nav.currentDestination?.route)
        }
    }

    @Test fun dockSelectionFollowsClicksDragsRestorationAndBack() {
        val restoration = StateRestorationTester(compose)
        lateinit var nav: NavHostController
        restoration.setContent {
            nav = rememberNavController()
            val entry by nav.currentBackStackEntryAsState()
            Column {
                NavHost(nav, startDestination = Destination.Card.route, modifier = Modifier.weight(1f)) {
                    composable(Destination.Card.route) { Text("门禁页面") }
                    composable(Destination.Timetable.route) { Text("课表页面") }
                    composable(Destination.Profile.route) { Text("设置") }
                }
                entry?.destination?.route?.let {
                    CampusDock(it, nav::selectTab, rememberLayerBackdrop(), Modifier.testTag("dock"))
                }
            }
        }
        compose.onNodeWithText("课表").performClick().assertIsSelected()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("课表页面").assertIsDisplayed()
        compose.onNodeWithText("课表").assertIsSelected()
        compose.runOnIdle { assertNull(nav.previousBackStackEntry) }
        compose.onNodeWithText("门禁码").performClick()
        compose.onNodeWithText("门禁码").assertIsSelected()
        compose.onNodeWithTag("dock").performTouchInput {
            swipe(percentOffset(.16f, .40f), percentOffset(.50f, .40f), 400)
        }
        compose.onNodeWithText("课表页面").assertIsDisplayed()
        compose.onNodeWithText("课表").assertIsSelected()
        compose.onNodeWithText("更多").performClick().assertIsSelected()
        compose.onNodeWithText("设置").assertIsDisplayed()
    }
}
