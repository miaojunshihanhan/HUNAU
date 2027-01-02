package com.campusbox.hunau

import com.campusbox.hunau.shared.academic.AcademicGateway

import androidx.test.platform.app.InstrumentationRegistry
import com.campusbox.hunau.feature.timetable.*
import com.campusbox.hunau.core.session.CampusSession
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.json.*
import java.time.LocalDate

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TimetableStopTest {
    @get:Rule val compose = createComposeRule()

    @Test fun stoppingFromDetailKeepsViewedWeek() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".uitest"))
        val repository = TimetableRepository(context, "stop-week-test")
        val lesson = Lesson("数学","","",1,1,2,1,3,0)
        val term = Term("测试",LocalDate.now(campusZone).with(java.time.DayOfWeek.MONDAY),3,listOf(lesson))
        repository.saveAcademic(term)
        val link = mutableStateOf<Pair<Int,String>?>(2 to term.occurrences(2,emptyMap()).single().key)
        val model = compose.runOnIdle { TimetableViewModel(repository, AcademicGateway(CampusSession("test"))) {} }
        compose.setContent {
            CompositionLocalProvider(LocalCourseLink provides link) { TimetableScreen(model, 0.dp) }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("停课").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("停课").performClick()
        compose.waitUntil(5000) { model.state.changes.size == 1 }
        compose.onNodeWithText("第2周", substring = true).assertIsDisplayed()
        val saved = runBlocking { repository.read() }
        assertTrue(saved.term!!.weekLessons(2).isEmpty())
        assertEquals(1, saved.term!!.weekLessons(1).size)
    }
}

class TimetableImportTest {
    @Test fun importIconOpensBothSources() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = TimetableRepository(instrumentation.targetContext, "ui-test")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val model = TimetableViewModel(repository, AcademicGateway(CampusSession("test"))) {}
                activity.setContent { TimetableScreen(model, 0.dp) }
            }
            fun find(label: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
                for (index in 0 until node.childCount) find(label, node.getChild(index))?.let { return it }
                return null
            }
            fun awaitNode(label: String): AccessibilityNodeInfo {
                repeat(50) {
                    find(label)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("未找到 $label")
            }
            val icon = awaitNode("导入课表")
            assertNull(find("上次导入"))
            assertTrue(icon.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitNode("从教务导入")
            awaitNode("从Wakeup课程表备份导入")
            awaitNode("上次导入")
        }
    }
    @Test fun semesterPreservesGapsAndSurvivesReopening() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val sample = context.assets.open("academic-week.json").bufferedReader().use { it.readText() }
        fun week(number: Int): JSONObject {
            val json = JSONObject(sample)
            if (number == 13 || number > 16) json.getJSONArray("data").getJSONObject(0).put("courses", JSONArray())
            return json
        }
        val progress = mutableListOf<Int>()
        val term = academicTerm(::week) { progress.add(it) }
        assertEquals((1..20).toList(), progress)
        assertEquals(LocalDate.of(2026, 9, 7), term.start)
        val lessons = term.lessons.filter { it.name == "操作系统" }
        assertEquals(listOf(1..12, 14..16), lessons.map { it.first..it.last })
        assertTrue(lessons.all { it.node == 5 && it.length == 2 && it.day == 3 })
        val repository = TimetableRepository(InstrumentationRegistry.getInstrumentation().targetContext, "academic-test")
        val saved = repository.saveAcademic(term)
        assertEquals(saved, TimetableRepository(InstrumentationRegistry.getInstrumentation().targetContext, "academic-test").read())
        assertTrue(runCatching {
            repository.saveAcademic(academicTerm({ if (it == 7) throw java.io.IOException() else week(it) }) {})
        }.isFailure)
        assertEquals(saved, repository.read())
    }

    @Test fun failedImportsPreserveLastGoodSchedule() = runBlocking {
        val repository = TimetableRepository(InstrumentationRegistry.getInstrumentation().targetContext, "wakeup-test")
        val source = listOf("{}", "[]", """{"tableName":"春季","maxWeek":18,"startDate":"2026-3-2"}""",
            """[{"id":1,"courseName":"数学"}]""",
            """[{"id":1,"day":1,"startNode":1,"step":2,"startWeek":1,"endWeek":18}]""").joinToString("\n")
        val saved = repository.importStream(source.byteInputStream())
        assertEquals("数学", saved.term!!.lessons.single().name)
        assertEquals(saved, repository.read())
        val stop = Change(listOf(saved.term!!.instances().first()),null,null,"")
        repository.adjust(saved,listOf(stop))
        assertTrue(repository.read().term!!.weekLessons(1).isEmpty())
        val replaced = repository.importStream(source.byteInputStream())
        assertTrue(replaced.changes.isEmpty())
        assertEquals(saved.term,repository.read().term)
        for (invalid in listOf("invalid".toByteArray(), ByteArray(2_000_001))) {
            assertTrue(runCatching { repository.importStream(invalid.inputStream()) }.isFailure)
            assertEquals(replaced, repository.read())
        }
    }
}
