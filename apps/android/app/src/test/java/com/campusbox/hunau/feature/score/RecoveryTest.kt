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

    @Test fun skipsFutureAndEmptyTermsAndRestoresDesktop() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            val terms = (3 downTo 1).map { Semester("$it", "$it", it == 2) }
            org.mockito.Mockito.doReturn(terms).`when`(api).semesters()
            val grade = desktopGrade(mapOf("课程名称" to "示例", "开课学期" to "2"))
            org.mockito.Mockito.doReturn(listOf(grade)).`when`(api).grades("1")
            val desktop = Transcript(listOf(grade), emptyMap())
            var saved: SavedScores? = null
            val first = ScoreModel(api, { delay(1200); desktop }, io = dispatcher, persist = { saved = it })
            advanceTimeBy(900)
            assertEquals("1", first.selected?.id)
            org.mockito.Mockito.verify(api, org.mockito.Mockito.never()).grades("3")
            advanceUntilIdle()
            assertEquals("2", first.selected?.id)
            val cached = requireNotNull(saved)
            val restored = ScoreModel(api, { throw IOException() }, io = dispatcher,
                now = { cached.stamp + 600001 }, saved = cached)
            assertEquals(cached.stamp, restored.lastDesktop)
            advanceUntilIdle()
            assertSame(desktop, restored.transcript)
            org.mockito.Mockito.verify(api).semesters()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun mobileSessionErrorDoesNotStopDesktopRetries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doAnswer { throw SessionExpired() }.`when`(api).semesters()
            var calls = 0
            val model = ScoreModel(api, {
                if (++calls < 3) throw IOException()
                Transcript(emptyList(), emptyMap())
            }, io = dispatcher)
            model.monitor { true }
            advanceUntilIdle()
            assertNotNull(model.transcript)
            assertEquals(3, calls)
            org.mockito.Mockito.verify(api).semesters()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun retriesDesktopAfterMobileFallbackOnReentry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            var attempts = 0
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doReturn(listOf(Semester("2", "第二学期", false), Semester("1", "第一学期", true))).`when`(api).semesters()
            val grade = Grade("数学", "90", null, null, null, null, null)
            org.mockito.Mockito.doReturn(listOf(grade)).`when`(api).grades("1")
            val detailed = Transcript(emptyList(), mapOf("所修门数" to "0"))
            val model = ScoreModel(api, desktop = {
                if (++attempts == 1) throw SessionExpired()
                detailed
            }, io = dispatcher)
            advanceUntilIdle()
            assertEquals("1", model.selected?.id)
            assertEquals("90", model.grades?.single()?.score)
            assertNull(model.transcript)
            model.pause()
            model.resume(false)
            advanceUntilIdle()
            assertSame(detailed, model.transcript)
            assertEquals(2, attempts)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun slowDesktopShowsMobileAfter800msThenReplacesIt() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            val row = Grade("数学", "90", "2", null, null, null, null)
            org.mockito.Mockito.doReturn(listOf(Semester("2", "第二学期", false))).`when`(api).semesters()
            org.mockito.Mockito.doReturn(listOf(row)).`when`(api).grades("2")
            val desktop = Transcript(listOf(row.copy(score = "91", fields = mapOf("开课学期" to "2"))), emptyMap())
            val model = ScoreModel(api, desktop = { delay(1500); desktop }, io = dispatcher)
            advanceTimeBy(800)
            org.mockito.Mockito.verifyNoInteractions(api)
            runCurrent()
            assertSame(row, model.grades?.single())
            assertFalse(model.showProgress)
            assertTrue(model.busy)
            advanceUntilIdle()
            assertEquals("91", model.grades?.single()?.score)
            assertFalse(model.busy)
            assertFalse(model.waiting)
            org.mockito.Mockito.verify(api).grades("2")
        } finally { Dispatchers.resetMain() }
    }

    @Test fun fastDesktopAndCancelledLoadSkipMobile() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            val result = Transcript(emptyList(), emptyMap())
            val fast = ScoreModel(api, desktop = { delay(799); result }, io = dispatcher)
            val cancelled = ScoreModel(api, desktop = { delay(1500); result }, io = dispatcher)
            advanceTimeBy(500)
            cancelled.pause()
            advanceUntilIdle()
            assertSame(result, fast.transcript)
            assertNull(cancelled.transcript)
            org.mockito.Mockito.verifyNoInteractions(api)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun mobileFailureDoesNotInterruptDesktop() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doAnswer { throw SessionExpired() }.`when`(api).semesters()
            val result = Transcript(emptyList(), emptyMap())
            val model = ScoreModel(api, desktop = { delay(1200); result }, io = dispatcher)
            advanceUntilIdle()
            assertSame(result, model.transcript)
            assertNull(model.error)
            org.mockito.Mockito.verify(api).semesters()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun mobileFallbackRetriesEverySecondUntilDesktopSucceeds() = runTest {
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
            val model = ScoreModel(api, io = dispatcher, desktop = {
                    calls += currentTime
                    if (calls.size < 6) throw SessionExpired()
                    detailed
                }, onAuthorized = { saved++ })
            model.monitor { true }
            advanceTimeBy(4999)
            assertEquals(listOf(0L, 1000L, 2000L, 3000L, 4000L), calls)
            assertSame(mobile, model.grades?.single())
            assertNull(model.error)
            assertTrue(model.waiting)
            advanceUntilIdle()
            assertEquals(listOf(0L, 1000L, 2000L, 3000L, 4000L, 5000L), calls)
            assertSame(detailed, model.transcript)
            assertEquals("88", model.grades?.single()?.fields?.get("平时成绩"))
            assertEquals(1, saved)
            assertFalse(model.waiting)
            org.mockito.Mockito.verify(api).grades("2")
            org.mockito.Mockito.verify(api).semesters()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun recoveryPausesAndHonorsRateLimits() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val api = org.mockito.Mockito.mock(ScoreApi::class.java)
            org.mockito.Mockito.doReturn(listOf(Semester("1", "第一学期", true))).`when`(api).semesters()
            org.mockito.Mockito.doReturn(emptyList<Grade>()).`when`(api).grades("1")
            var attempts = 0
            val model = ScoreModel(api, io = dispatcher, desktop = {
                if (++attempts == 1) throw IOException()
                throw ServiceHttpError(429)
            })
            model.monitor { true }
            advanceTimeBy(250)
            model.pause()
            advanceTimeBy(5000)
            assertEquals(1, attempts)
            model.monitor { true }
            model.resume(false)
            advanceUntilIdle()
            assertEquals(2, attempts)
            assertFalse(model.waiting)
            assertEquals(emptyList<Grade>(), model.grades)
            assertNull(model.error)
        } finally { Dispatchers.resetMain() }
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
            assertEquals(listOf(0L,3000L,4000L,5000L,6000L,7000L,8000L,9000L),calls)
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
