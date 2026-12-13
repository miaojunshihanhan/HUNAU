package com.campusbox.hunau.feature.repair

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepairMobileTest {
    @Test fun acceptsMainlandMobileFormat() {
        assertTrue(validRepairMobile("13800000000"))
        assertTrue(validRepairMobile("19900000000"))
    }

    @Test fun rejectsWrongLengthPrefixAndNonDigits() {
        listOf("", "1380000000", "138000000000", "12800000000", "23800000000",
            "1380000000a", "138 0000000").forEach { assertFalse(validRepairMobile(it)) }
    }
}
