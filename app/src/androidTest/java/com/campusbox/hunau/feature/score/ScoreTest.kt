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

class ScoreTest {
    @get:Rule val compose = createComposeRule()

    private val terms = """{"code":1,"data":[{"semesterId":"2"},{"semesterId":"1","isdqxq":1}]}"""
    private val scores = """{"code":"1","data":[{"achievement":[
        {"courseName":"高等数学","credit":2.5,"fraction":59,"usualScore":85,"finalScore":48,"gradePoint":0,"examinationNature":"补考","kcbh":"A1"},
        {"courseName":"体育","credit":"1","fraction":"优秀"}]}]}"""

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

    @Test fun switchSemesterAndRetry() {
        var calls = 0
        val api = ScoreApi({ "test" }) { _, id ->
            when (id) {
                null -> JSONObject(terms)
                "1" -> JSONObject(scores)
                else -> if (++calls == 1) throw IOException() else JSONObject("""{"code":1,"data":[]}""")
            }
        }
        compose.setContent {
            ScoreScreen(remember { ScoreModel(api) }, true, 0.dp) {}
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
        compose.onNodeWithText("1").performClick()
        compose.onAllNodesWithText("2").onLast().performClick()
        awaitText("重试")
        compose.onNodeWithText("重试").performClick()
        awaitText("该学期暂无成绩")
        compose.onNodeWithText("高等数学").assertDoesNotExist()
    }
}
