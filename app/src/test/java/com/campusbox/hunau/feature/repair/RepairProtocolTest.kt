package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test

class RepairProtocolTest {
    @Test fun signatureMatchesReferencePayload() {
        assertEquals("3fd443721b0a5747f3fae4dc20dc448e10", stamp("""{"a":1}""",16L))
    }

    @Test fun campusDatesAreIndependentOfDeviceZone() {
        assertEquals("2026-09-08 11:48", dateText("1788839297264"))
        assertEquals(0L,timestamp("1970/01/01 08:00"))
        assertEquals("2026-09-08", dateText("2026-09-08",true))
        assertNull(timestamp("2026-02-30"))
    }

    @Test fun separateWorkflowsAndQueues() {
        assertEquals(listOf("后勤报修","校园网络报修","一校通报修","业务系统报修"), catalogs.map { it.title })
        assertEquals(4,catalogs.distinctBy { it.id }.size)
        assertEquals(4,catalogs.distinctBy { it.process }.size)
        assertEquals(3,Folder.entries.distinctBy { it.method }.size)
    }
}
