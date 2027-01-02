package com.campusbox.hunau.feature.score

import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ScoreTest {
    @get:Rule val compose = createComposeRule()

    private val terms = """{"code":1,"data":[{"semesterId":"2","semesterName":"第二学期"},{"semesterId":"1","semesterName":"第一学期","isdqxq":1}]}"""
    private val scores = """{"code":"1","data":[{"achievement":[
        {"courseName":"高等数学","credit":2.5,"fraction":59,"usualScore":85,"finalScore":48,"gradePoint":0,"examinationNature":"补考","kcbh":"A1"},
        {"courseName":"体育","credit":"1","fraction":"优秀"}]}]}"""

    @Test fun restoresOnlySavedAccount() = kotlinx.coroutines.runBlocking {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val db = java.util.UUID.randomUUID().toString()
        val store = com.campusbox.hunau.core.storage.CampusLocalStore(context, db)
        val fields = mapOf("课程名称" to "示例", "开课学期" to "1", "成绩" to "92", "平时成绩" to "90")
        val saved = SavedScores(Transcript(listOf(desktopGrade(fields)), mapOf("平均成绩" to "92")), 1234)
        store.setSetting("scores.v1.A", saved.encode())
        store.flush()
        val restored = com.campusbox.hunau.core.storage.CampusLocalStore(context, db)
        assertEquals(saved, SavedScores.decode(restored.setting("scores.v1.A")))
        assertNull(SavedScores.decode(restored.setting("scores.v1.B")))
        assertNull(SavedScores.decode("{"))
    }

    @Test fun renewOnceAndParse() {
        var count = 0
        val api = ScoreApi({ (++count).toString() }) { token, _ ->
            JSONObject(if (token == "1") """{"code":0}""" else scores)
        }
        val rows = api.grades("1")
        assertEquals(2, count)
        assertEquals("3.5", rows.totalCredits())
        assertEquals("补考", rows.first().exam)
        assertTrue(rows.first().failed)
        assertEquals("优秀", rows.last().score)
        assertFalse(rows.last().failed)
    }

    @Test fun levelExamBadgeInListAndDetails() {
        val api = ScoreApi({ "test" }) { _, id -> JSONObject(if (id == null) terms else scores) }
        compose.setContent {
            val model = remember {
                ScoreModel(api, loadExams = {
                    listOf(LevelExam("大学英语四级", "2025-06-01", "425", "", mapOf("总分" to "425")))
                })
            }
            ScoreScreen(model, false, 0.dp) {}
        }
        compose.onNodeWithText("课程成绩").assertIsSelected()
        compose.onNodeWithText("等级考试成绩").performClick().assertIsSelected()
        compose.waitUntil(5000) { compose.onAllNodesWithText("通过").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("大学英语四级").performClick()
        compose.onNode(hasText("通过") and hasAnyAncestor(isDialog())).assertExists()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("课程成绩").performClick().assertIsSelected()
        compose.onNodeWithText("大学英语四级").assertDoesNotExist()
    }

    @Test fun mobilePreviewAppearsWhileDesktopIsStillLoading() {
        val finish = CountDownLatch(1)
        val api = ScoreApi({ "test" }) { _, id -> JSONObject(if (id == null) terms else scores) }
        lateinit var model: ScoreModel
        compose.setContent {
            model = remember {
                ScoreModel(api, desktop = {
                    check(finish.await(10, TimeUnit.SECONDS))
                    Transcript(listOf(Grade("高等数学", "91", "2.5", null, null, null, null,
                        fields = mapOf("开课学期" to "2"))), emptyMap())
                })
            }
            ScoreScreen(model, true, 0.dp) {}
        }
        try {
            compose.waitUntil(5000) { model.grades != null }
            compose.onNodeWithText("移动端教务").assertExists()
            compose.onNodeWithText("59").assertExists()
            compose.runOnIdle {
                assertTrue(model.busy)
                assertFalse(model.showProgress)
            }
        } finally { finish.countDown() }
        compose.waitUntil(5000) { model.transcript != null && !model.busy }
        compose.onNodeWithText("91").assertExists()
        compose.onNodeWithText("59").assertDoesNotExist()
    }

    @Test fun lateMobileResponseCannotOverwriteDesktop() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val api = ScoreApi({ "test" }) { _, id ->
            if (id == null) JSONObject(terms) else {
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                finished.countDown()
                JSONObject(scores)
            }
        }
        lateinit var model: ScoreModel
        compose.setContent {
            model = remember {
                ScoreModel(api, desktop = {
                    check(started.await(5, TimeUnit.SECONDS))
                    Transcript(listOf(Grade("高等数学", "91", "2.5", null, null, null, null,
                        fields = mapOf("开课学期" to "2"))), emptyMap())
                })
            }
            ScoreScreen(model, true, 0.dp) {}
        }
        try {
            compose.waitUntil(7000) { model.transcript != null && !model.busy }
            compose.onNodeWithText("91").assertExists()
        } finally { release.countDown() }
        compose.waitUntil(3000) { finished.count == 0L }
        compose.runOnIdle { assertEquals("91", model.grades?.single()?.score) }
        compose.onNodeWithText("移动端教务").assertDoesNotExist()
    }

    @Test fun mobileGradesUpgradeWithoutTappingRefresh() {
        val api = ScoreApi({ "test" }) { _, id -> JSONObject(if (id == null) terms else scores) }
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        lateinit var model: ScoreModel
        compose.setContent {
            model = remember {
                ScoreModel(api, desktop = {
                    if (attempts.incrementAndGet() <= 4) throw IOException()
                    started.countDown()
                    check(finish.await(10, TimeUnit.SECONDS))
                    Transcript(listOf(Grade("高等数学", "91", "2.5", "A1", null, null, null,
                        fields = mapOf("开课学期" to "2", "平时成绩" to "98"))), emptyMap())
                })
            }
            ScoreScreen(model, true, 0.dp) {}
        }
        try {
            compose.waitUntil(8000) { started.count == 0L }
            compose.onNodeWithText("移动端教务").assertExists()
            compose.onNodeWithText("高等数学").assertExists()
            compose.runOnIdle { assertFalse(model.showProgress) }
        } finally { finish.countDown() }
        compose.waitUntil(5000) { model.transcript != null && !model.busy }
        compose.onNodeWithText("电脑端教务", substring = true).assertExists()
        assertEquals(5, attempts.get())
        compose.onNodeWithText("98").assertExists()
        compose.onNodeWithText("移动端教务").assertDoesNotExist()
    }

    @Test fun switchSemesterAndRetry() {
        var calls = 0
        val api = ScoreApi({ "test" }) { _, id ->
            when (id) {
                null -> JSONObject(terms.replace("\"isdqxq\":1", "\"isdqxq\":0"))
                "2" -> JSONObject(scores)
                else -> if (++calls == 1) throw IOException() else JSONObject("""{"code":1,"data":[]}""")
            }
        }
        lateinit var model: ScoreModel
        compose.setContent {
            model = remember { ScoreModel(api) }
            ScoreScreen(model, true, 0.dp) {}
        }
        fun awaitText(label: String) {
            compose.waitUntil(5000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        }
        awaitText("高等数学")
        listOf("总成绩", "平时成绩", "期末成绩", "绩点", "59", "85", "48", "0").forEach {
            compose.onAllNodesWithText(it).onFirst().assertExists()
        }
        compose.onNodeWithText("高等数学").performScrollTo().performClick()
        compose.onNodeWithText("A1").assertExists()
        compose.onNodeWithText("关闭").performClick()
        // 缺少当前标记且学期 ID 不含日期时，保留服务端学期顺序。
        assertEquals("2", model.selected?.id)
        compose.onNodeWithText("第二学期").performClick()
        compose.onNodeWithText("第一学期").performClick()
        compose.waitUntil(5000) { model.error != null && !model.busy }
        assertEquals(1, calls)
        compose.onNodeWithText("暂无成绩").assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新成绩").performClick()
        awaitText("暂无成绩")
        assertEquals(2, calls)
        compose.onNodeWithText("高等数学").assertDoesNotExist()
    }
}
