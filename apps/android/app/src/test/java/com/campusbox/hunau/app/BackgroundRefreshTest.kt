package com.campusbox.hunau.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.campusbox.hunau.core.notification.awaitBroadcastDeadline
import org.junit.Assert.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundRefreshTest {
    @Test fun cancelsWorkAtBroadcastDeadline() = runTest {
        val work = launch { delay(60_000); error("超时后不应继续提交") }
        work.awaitBroadcastDeadline(100)
        assertTrue(work.isCancelled)
    }

    @Test fun waitsForIndependentChecksAfterFailure() = runTest {
        val finished = mutableListOf<String>()
        runChecks({ error("offline") }, { delay(20); finished.add("orders") }, { finished.add("homework") })
        assertEquals(listOf("homework", "orders"), finished)
    }
}
