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

    @Test fun selectsHighestApkAcrossPages() {
        val result = latestRelease { page ->
            when (page) {
                1 -> ReleasePage(listOfNotNull(androidRelease("v2", "", listOf("a.ipa"))), true)
                2 -> ReleasePage(listOfNotNull(
                    androidRelease("v1.9", "old", listOf("a.apk")),
                    androidRelease("v1.10", "new", listOf("a.ipa", "a #%.APK")),
                    androidRelease("v1.11-beta", "", listOf("a.apk"))
                ), false)
                else -> error("unexpected page")
            }
        }
        assertEquals("v1.10", result?.tag)
        assertEquals("new", result?.notes)
        assertEquals("$R2_PUBLIC_BASE_URL/HUNAU_releases/a%20%23%25.APK", result?.apk)
    }

    @Test fun rejectsUnsafeAndSplitPackagesAndPrefersStandardName() {
        assertNull(androidRelease("v1", "", listOf("../a.apk", "a-arm64.apk")))
        assertNull(androidRelease("v1", "", listOf("a.ipa")))
        val release = androidRelease("v1", "", listOf("universal.apk", "HUNAU-release-ver1.apk"))
        assertTrue(release?.apk.orEmpty().endsWith("/HUNAU-release-ver1.apk"))
    }

    @Test fun usesOnlyR2DownloadRoute() {
        val apk = "https://download.example.com/HUNAU_releases/HUNAU-release-ver1.5.apk"
        val routes = downloadRoutes(apk)
        assertEquals(listOf("Cloudflare R2" to apk), routes)
    }
}
