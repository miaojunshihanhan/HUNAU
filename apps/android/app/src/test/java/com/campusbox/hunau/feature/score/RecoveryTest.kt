package com.campusbox.hunau.feature.score

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import com.campusbox.hunau.feature.water.defaultDevice
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecoveryTest {
    @Test fun concurrentReadsShareRenewalAndIsolateAccounts() = runTest {
        val first = CampusSession("test-a")
        val second = CampusSession("test-b")
        val count = java.util.concurrent.atomic.AtomicInteger()
        first.attachReauthentication {
            count.incrementAndGet()
            first.replaceFrom(CampusSession(first.account))
        }
        val before = first.revision
        val student = first.studentRevision
        val exchanges = java.util.concurrent.atomic.AtomicInteger()
        List(8) {
            async(Dispatchers.Default) {
                first.renewIfUnchanged(before)
                first.renewStudent(student) { exchanges.incrementAndGet() }
            }
        }.awaitAll()
        assertEquals(1,count.get())
        assertEquals(1,exchanges.get())
        assertEquals(0L,second.revision)
        assertEquals(0L,second.studentRevision)
    }

    @Test fun writesAreNeverTransientReads() {
        assertEquals(RequestFailure.Transient, IOException().requestFailure())
        assertEquals(RequestFailure.Unconfirmed, IOException().requestFailure(write = true))
        assertEquals(RequestFailure.Authentication, SessionExpired().requestFailure())
    }

    @Test fun resetChoosesLatestKnownTerm() {
        val all = Semester("", "全部学期", false)
        val unknown = Semester("学期未知", "学期未知", false)
        assertEquals("", latestTerm(listOf(all, unknown)))
        assertEquals("2025-2", latestTerm(listOf(all, unknown, Semester("2025-2","春",false), Semester("2025-1","秋",false))))
    }
    @Test fun filteredMetricsExcludeTranscriptAverages() {
        val rows = listOf(Grade("数学", "90", "2.5", null, null, null, null))
        val totals = mapOf("所修门数" to "8", "所修总学分" to "16", "平均成绩" to "80")
        val expected = listOf("课程数量" to "1", "总学分" to "2.5")
        assertEquals(expected, rows.courseMetrics("2025-2", CourseFilter(), totals))
        assertEquals(expected, rows.courseMetrics("", CourseFilter(query = "数学"), totals))
        assertEquals("80", rows.courseMetrics("", CourseFilter(), totals).toMap()["平均成绩"])
    }

    @Test fun retriesDesktopAfterMobileFallbackOnReentry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            var attempts = 0
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doReturn(listOf(Semester("2", "第二学期", false), Semester("1", "第一学期", true))).`when`(api).semesters()
            val grade = Grade("数学", "90", null, null, null, null, null)
            org.mockito.Mockito.doReturn(listOf(grade)).`when`(api).grades("2")
            val detailed = Transcript(emptyList(), mapOf("所修门数" to "0"))
            val model = ScoreModel(api, desktop = {
                if (++attempts == 1) throw SessionExpired()
                detailed
            }, io = dispatcher)
            advanceUntilIdle()
            assertEquals("2", model.selected?.id)
            assertEquals("90", model.grades?.single()?.score)
            assertNull(model.transcript)
            model.pause()
            model.resume(false)
            advanceUntilIdle()
            assertSame(detailed, model.transcript)
            assertEquals(2, attempts)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun mobileFallbackQuicklyUpgradesWithoutRefetchingMobile() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            val mobile = Grade("数学", "90", "2", null, null, null, null)
            org.mockito.Mockito.doReturn(listOf(Semester("2", "第二学期", false))).`when`(api).semesters()
            org.mockito.Mockito.doReturn(listOf(mobile)).`when`(api).grades("2")
            val detailed = Transcript(listOf(mobile.copy(fields = mapOf("开课学期" to "2", "平时成绩" to "88"))), emptyMap())
            val calls = mutableListOf<Long>()
            var saved = 0
            val model = ScoreModel(api, desktop = { throw SessionExpired() }, io = dispatcher,
                quickDesktop = {
                    calls += currentTime
                    if (calls.size < 3) throw SessionExpired()
                    detailed
                }, onAuthorized = { saved++ })
            model.monitor { true }
            advanceTimeBy(1599)
            assertEquals(listOf(300L, 800L), calls)
            assertSame(mobile, model.grades?.single())
            assertNull(model.error)
            assertTrue(model.waiting)
            advanceUntilIdle()
            assertEquals(listOf(300L, 800L, 1600L), calls)
            assertSame(detailed, model.transcript)
            assertEquals("88", model.grades?.single()?.fields?.get("平时成绩"))
            assertEquals(1, saved)
            assertFalse(model.waiting)
            org.mockito.Mockito.verify(api).grades("2")
            org.mockito.Mockito.verify(api).semesters()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun quickRecoveryPausesAndHonorsRateLimits() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doReturn(listOf(Semester("1", "第一学期", true))).`when`(api).semesters()
            org.mockito.Mockito.doReturn(emptyList<Grade>()).`when`(api).grades("1")
            var attempts = 0
            val model = ScoreModel(api, desktop = { throw IOException() }, io = dispatcher,
                quickDesktop = { attempts++; throw ServiceHttpError(429) })
            model.monitor { true }
            advanceTimeBy(250)
            model.pause()
            advanceTimeBy(5000)
            assertEquals(0, attempts)
            model.monitor { true }
            model.resume(false)
            advanceUntilIdle()
            assertEquals(1, attempts)
            assertFalse(model.waiting)
            assertEquals(emptyList<Grade>(), model.grades)
            assertNull(model.error)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun quickRecoverySlowsDownAfterThreeAttempts() {
        assertEquals(listOf(300L, 500L, 800L, 2000L, 4000L, 8000L, 16000L, 32000L, 32000L),
            (0..8).map { desktopRetry(it, true).delayMillis })
        assertEquals(3, (0..8).count { desktopRetry(it, true).quick })
        assertFalse(desktopRetry(0, false).quick)
    }

    @Test fun retryWhileVisibleAndOnline() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val calls = mutableListOf<Long>()
            var online = true
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doReturn(emptyList<Semester>()).`when`(api).semesters()
            val model = ScoreModel(api, desktop = {
                calls += currentTime
                if (calls.size < 8) throw IOException()
                Transcript(emptyList(), emptyMap())
            }, io=dispatcher)
            model.monitor { online }
            runCurrent()
            online = false
            advanceTimeBy(3000)
            assertEquals(1,calls.size)
            online = true
            advanceUntilIdle()
            assertEquals(listOf(0L,3000L,5000L,9000L,17000L,33000L,65000L,97000L),calls)
            assertNotNull(model.transcript)
            assertFalse(model.waiting)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun retryOnlyTransientReads() = runTest {
        val calls = mutableListOf<Long>()
        val value = readRequest {
            calls.add(currentTime)
            if (calls.size == 1) throw IOException()
            if (calls.size == 2) throw ServiceHttpError(503)
            "ok"
        }
        assertEquals("ok", value)
        assertEquals(listOf(0L,400L,1600L), calls)
        var rejected = 0
        runCatching { readRequest<Unit> { rejected++; throw ServiceHttpError(400) } }
        assertEquals(1, rejected)
    }

    @Test fun keepsLastDesktopOnFailureAndRecoversInSameModel() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            var calls = 0
            var offline = false
            val api = ScoreApi({ error("unexpected mobile query") }) { _, _ -> error("unexpected") }
            val model = ScoreModel(api, desktop = {
                calls++
                if (offline) throw IOException()
                Transcript(emptyList(), mapOf("所修门数" to "0"))
            }, now = { currentTime + 1 }, io = dispatcher)
            model.resume(false)
            advanceUntilIdle()
            val original = model.transcript
            assertNotNull(original)
            model.resume(false)
            advanceUntilIdle()
            assertEquals(1,calls)
            advanceTimeBy(600_000)
            offline = true
            model.resume(false)
            advanceUntilIdle()
            assertEquals(2,calls)
            assertSame(original, model.transcript)
            assertNotNull(model.error)
            offline = false
            model.refresh()
            advanceUntilIdle()
            assertEquals(3,calls)
            assertNull(model.error)
            assertEquals(currentTime + 1, model.lastDesktop)
            assertEquals(original, model.transcript)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun deviceSelectionPreservesLeadingZeros() {
        val bound = listOf("bad", "001111", "000012")
        assertEquals("000012", defaultDevice(bound,"000012"))
        assertEquals("001111", defaultDevice(bound,"999999"))
        assertEquals("000012", defaultDevice(emptyList(),"000012"))
        assertEquals("", defaultDevice(emptyList(),null))
    }
}
