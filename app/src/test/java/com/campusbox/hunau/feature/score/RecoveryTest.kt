package com.campusbox.hunau.feature.score

import com.campusbox.hunau.app.*
import com.campusbox.hunau.feature.water.defaultDevice
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecoveryTest {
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
            assertEquals(4,calls)
            assertSame(original, model.transcript)
            assertNotNull(model.error)
            offline = false
            model.refresh()
            advanceUntilIdle()
            assertEquals(5,calls)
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
