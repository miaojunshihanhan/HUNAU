package com.campusbox.hunau

import android.appwidget.AppWidgetHostView
import android.widget.RemoteViews
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import android.view.View
import android.view.ViewGroup

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.*
import androidx.test.platform.app.InstrumentationRegistry
import com.campusbox.hunau.feature.timetable.*
import com.campusbox.hunau.ui.theme.HUNAUTheme
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.*

class CourseDisplayTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val lesson = Lesson("微机原理与接口技术（计算机组成原理）","十三教108","王老师、李老师",1,1,2,1,20,0)
    private val term = Term("秋",LocalDate.of(2026,9,7),20,listOf(lesson,lesson.copy(name="实验",node=2)))
    @Test fun longFieldsWrap() {
        fun root(view: View): RootForTest? {
            if (view is RootForTest) return view
            if (view is ViewGroup) for (i in 0 until view.childCount) root(view.getChildAt(i))?.let { return it }
            return null
        }
        for ((w,s) in listOf(320 to 1f,360 to 1.3f,430 to 1f)) {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        HUNAUTheme {
                            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,s)) {
                                Box(Modifier.requiredWidth(w.dp)) {
                                    TimetableLayout(term,1,term.start,periods(ctx),0.dp) {}
                                }
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val seen = mutableSetOf<String>()
                    fun checkNode(node: SemanticsNode) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        layouts.forEach {
                            val text = it.layoutInput.text.text
                            seen.add(text)
                            val last = it.lineCount - 1
                            assertTrue("$w $s $text ${it.size} ${it.multiParagraph.width} × ${it.multiParagraph.height}",
                                last >= 0 && !it.isLineEllipsized(last) && it.getLineEnd(last) == text.length &&
                                it.multiParagraph.height <= it.size.height+1 &&
                                (0..last).all { line -> it.getLineRight(line) <= it.size.width+1 })
                        }
                        node.children.forEach(::checkNode)
                    }
                    checkNode(requireNotNull(root(activity.window.decorView)).semanticsOwner.unmergedRootSemanticsNode)
                    for (text in listOf(lesson.name,"@"+lesson.room,lesson.teacher,"实验","08:00","08:45"))
                        assertTrue("$text missing: $seen",text in seen)
                }
            }
        }
    }
    @Test fun notificationStages() {
        val row = term.occurrences(1,periods(ctx)).first()
        val now = row.remind(20)!!
        val before = CourseLiveProvider.build(ctx,row,now)
        assertEquals(row.lesson.name,before.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals(row.lesson.room,before.extras.getString(android.app.Notification.EXTRA_TEXT))
        assertEquals("20分钟",before.extras.getString(android.app.Notification.EXTRA_SUB_TEXT))
        assertEquals(300000L,before.timeoutAfter)
        val updated = MinuteReminder.format(android.app.Notification.Builder.recoverBuilder(ctx,before),
            row.start!!,now + 60000,now + 300000).build()
        assertEquals("19分钟",updated.extras.getString(android.app.Notification.EXTRA_SUB_TEXT))
        assertEquals(240000L,updated.timeoutAfter)
    }
    @Test fun widgetsInflateWithAndWithoutCourses() {
        val rows = term.occurrences(1,periods(ctx))
        val widgets = mutableListOf<RemoteViews>()
        for (data in listOf(term,null)) {
            CourseWidgets.render(ctx,if(data==null) null else "widget-test",data,1,term.start,
                if(data==null) emptyList() else rows,rows.first().start!!, intArrayOf(-1),intArrayOf(-2)) { _,v -> widgets.add(v) }
        }
        assertEquals(4,widgets.size)
        instrumentation.runOnMainSync {
            for ((index,widget) in widgets.withIndex()) {
                val parent = AppWidgetHostView(ctx)
                val view = widget.apply(ctx,parent)
                assertNotNull(view)
                val spec = View.MeasureSpec.makeMeasureSpec(900,View.MeasureSpec.EXACTLY)
                view.measure(spec,spec)
                view.layout(0,0,900,900)
                val list = view.findViewById<android.widget.ListView>(R.id.agenda)
                if (index >= 2) {
                    assertEquals(View.GONE,list.visibility)
                    continue
                }
                val item = list.getChildAt(0) ?: error("No course row")
                if (index == 0) {
                    val slot = item.findViewById<View>(R.id.slot)
                    assertTrue((slot.background as android.graphics.drawable.GradientDrawable).cornerRadius > 0f)
                    assertNotNull(slot.backgroundTintList)
                } else {
                    // 新版系统会在 RemoteViews 集合项外再包一层宿主视图。
                    val row = item.findViewById<ViewGroup>(R.id.band)
                    val initialCount = row.childCount
                    assertEquals(8, initialCount)
                    val monday = row.getChildAt(1) as ViewGroup
                    val initialCourses = monday.childCount
                    repeat(6) {
                        widget.reapply(ctx,view)
                        view.measure(spec,spec)
                        view.layout(0,0,900,900)
                        val band = list.getChildAt(0).findViewById<ViewGroup>(R.id.band)
                        assertEquals(initialCount,band.childCount)
                        assertEquals(initialCourses,(band.getChildAt(1) as ViewGroup).childCount)
                    }
                    val card = list.getChildAt(0).findViewById<android.widget.TextView>(R.id.cell)
                    assertTrue(card.text.contains(lesson.name+"\n@"+lesson.room))
                    assertTrue(card.lineCount > 2)
                    assertEquals(card.text.length,card.layout.getLineEnd(card.lineCount-1))
                    assertTrue(card.layout.height <= card.height)
                }
            }
        }
    }
}
