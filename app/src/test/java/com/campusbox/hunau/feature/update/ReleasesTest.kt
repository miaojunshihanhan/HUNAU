package com.campusbox.hunau.feature.update

import org.junit.Assert.*
import org.junit.Test

class ReleasesTest {
    @Test fun comparesNumericTagsAndIgnoresTrailingZeros() {
        assertEquals(0, compareVersions("v1.0.0", "1.0"))
        assertTrue(compareVersions("v1.10", "1.9") > 0)
        assertTrue(compareVersions("1", "1.0.1") < 0)
        assertTrue(runCatching { compareVersions("preview", "1.0") }.isFailure)
    }

    @Test fun buildsSixDistinctMirrorsAndKeepsOfficialAssetLast() {
        val apk = "$REPO/releases/download/v1.0/app-release.apk"
        val routes = downloadRoutes(apk)
        assertEquals(7, routes.distinctBy { it.second }.size)
        assertTrue(routes.dropLast(1).all { it.second.endsWith("/$apk") })
        assertEquals(apk, routes.last().second)
    }
}
