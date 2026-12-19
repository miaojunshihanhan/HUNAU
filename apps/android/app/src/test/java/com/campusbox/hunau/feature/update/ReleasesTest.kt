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

    @Test fun usesOnlyR2DownloadRoute() {
        val apk = "https://download.example.com/HUNAU_releases/HUNAU-release-ver1.5.apk"
        val routes = downloadRoutes(apk)
        assertEquals(listOf("Cloudflare R2" to apk), routes)
    }
}
