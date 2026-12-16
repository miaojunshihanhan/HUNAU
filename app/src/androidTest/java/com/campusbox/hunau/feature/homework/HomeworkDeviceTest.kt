package com.campusbox.hunau.feature.homework

import android.app.Notification
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.ViewRootForTest
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import com.campusbox.hunau.ui.CampusRecordTabs
import com.campusbox.hunau.ui.theme.HUNAUTheme
import org.junit.Assert.*
import org.junit.Test

class HomeworkDeviceTest {

    private val now = System.currentTimeMillis()
    private val row = Homework("test","《数据结构》","实验报告与课程设计".repeat(4),Submission.Pending,now+23*HOUR,"","https://mooc1-api.chaoxing.com/")
    @Test fun tabsAndLargeDetail() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
            HUNAUTheme {
                var selected by remember { mutableIntStateOf(0) }
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.6f)) {
                    Column(Modifier.width(320.dp)) {
                        CampusRecordTabs(Submission.entries.map { it.label },selected,true) { selected = it }
                        if (selected == 2) HomeworkDetails(row,now) {}
                    }
                }
            }
        }
            }
            fun checkNode(label: String, click: Boolean) {
                repeat(40) {
                    var found = false
                    scenario.onActivity { activity ->
                        val decor = activity.window.decorView as android.view.ViewGroup
                        val root = decor.descendants.filterIsInstance<ViewRootForTest>().firstOrNull()
                            ?.semanticsOwner?.rootSemanticsNode ?: return@onActivity
                        fun visit(n: SemanticsNode) {
                            if (n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) {
                                found = if (click) n.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
                                    else n.size.height > 0
                            }
                            if (!found) n.children.forEach { visit(it) }
                        }
                        visit(root)
                    }
                    if (found) return
                    android.os.SystemClock.sleep(100)
                }
                error("未找到 $label")
            }
            checkNode("已完成",true)
            instrumentation.waitForIdleSync()
            checkNode("已截止",true)
            checkNode(row.title,false)
            checkNode("前往学习通",false)
        }
    }

    @Test fun alertAndLive() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val alert = HomeworkAlerts.notification(ctx,row,now,24,false)
        assertNotNull(alert.contentIntent)
        assertTrue(alert.extras.getString(Notification.EXTRA_TITLE)!!.contains("24"))
        if (android.os.Build.VERSION.SDK_INT >= 36) {
            val live = HomeworkAlerts.notification(ctx,row,now,24,true)
            assertTrue(live.hasPromotableCharacteristics())
            assertEquals(300000L,live.timeoutAfter)
            assertEquals("作业≤24h",live.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(alert.extras.getString(Notification.EXTRA_TEXT),live.extras.getString(Notification.EXTRA_TEXT))
            assertNull(live.extras.getString(Notification.EXTRA_SUB_TEXT))
        }
    }
}
