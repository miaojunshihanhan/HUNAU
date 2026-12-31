package com.campusbox.hunau.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundRefreshTest {
    @Test fun waitsForIndependentChecksAfterFailure() = runTest {
        val finished = mutableListOf<String>()
        runChecks({ error("offline") }, { delay(20); finished.add("orders") }, { finished.add("homework") })
        assertEquals(listOf("homework", "orders"), finished)
    }
}
