package com.campusbox.hunau.feature.repair

import org.junit.Assert.*
import org.junit.Test

class RepairAreaTest {
    @Test fun facilityRequiresProjectAndArea() {
        assertTrue(facilityFilters("", "xsssdh").isEmpty())
        assertTrue(facilityFilters("电工类", "").isEmpty())
        assertTrue(facilityFilters("电工类", "xsssdh") == mapOf("bxfl" to "供（用）电设施", "qyxx" to "xsssdh"))
        assertTrue(facilityFilters("基础设施", "xssszl") == mapOf("bxfl" to "基础设施", "qyxx" to "xssszl"))
    }

    @Test fun buildingUsesAreaCodeInsteadOfLookupId() {
        assertTrue(areaCode("xssszl", "lookup-uuid") == "xssszl")
        assertTrue(areaCode("", "xssszl") == "xssszl")
    }

    @Test fun buildingMustMatchSelectedArea() {
        assertTrue(buildingMatches("东湖","a",listOf("a"),"一栋"))
        assertFalse(buildingMatches("东湖","a",listOf("b"),"东湖一栋"))
        assertFalse(buildingMatches("东湖","a",emptyList(),"芷兰三栋"))
        assertTrue(buildingMatches("东湖区","a",emptyList(),"东湖一栋"))
    }
    @Test fun fixedCatalog() {
        assertEquals(5,projects.distinct().size)
        assertEquals("学生宿舍功能性服务设施",projects.last())
    }
}
