package com.campusbox.hunau.feature.library

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    @Test fun floorOrderAndDuration(){
        val names=listOf("10F","三楼","一层","二层","B1")
        assertEquals(listOf("B1","一层","二层","三楼","10F"),names.sortedBy(::floorNumber))
        assertEquals("二层",names.preferredFloor())
        assertEquals("3F",listOf("5F","3F").preferredFloor())
        assertEquals("1 小时 30 分钟",durationLabel(Slot("","08:30","10:00")))
    }
    @Test fun cancellationUsesLocalDay(){
        assertEquals(Slot("2025-01-01","08:00","09:00"),recordSlot("1735689600000","1735693200000"))
        assertEquals(Slot("","",""),recordSlot("",""))
    }
    @Test fun shanghaiHours() {
        assertEquals("07:00",clock("-3600000"))
        assertEquals("22:00",clock("50400000"))
        assertEquals("09:30",clock("09:30"))
        assertEquals("",clock("25:00"))
        assertEquals("",clock("暂停开放"))
    }
    @Test fun invalidGridAndSeatStates() {
        val c=Cell(1,1,"001")
        assertTrue(Layout(listOf(c),1,1).valid)
        assertFalse(Layout(listOf(c,c.copy(num="002")),1,1).valid)
        assertFalse(Layout(listOf(c.copy(x=-1)),1,1).valid)
        assertEquals("已占用",c.copy(label="已占用").status())
        assertEquals("不可用",c.copy(disabled=true).status())
        assertEquals("可预约",c.status())
    }
    @Test fun catalogHandlesShiftedColumns() {
        val (books,total)=catalog("""共 27 条搜索结果<div class=list><ul><li><input name=detailParam value=A>
            <div class=title>测试</div><div class=detail><p>ISBN：A1/2</p><p>信息：1 测试 匿名编著 A1/2 7-88004-367-5</p></div></li></ul></div>""")
        assertEquals(27,total)
        assertEquals("A",books.single().params["detailParam"])
        assertTrue(books.single().info.contains("索书号：A1/2"))
        assertTrue(catalog("共0条").first.isEmpty())
        assertThrows(IllegalStateException::class.java) { catalog("<title>登录</title>") }
    }
    @Test fun timeLimitsAndPauses(){
        val pauses=listOf("12:00" to "13:00")
        assertFalse(validRange("11:30","13:30",1.0,3.0,pauses))
        assertTrue(validRange("11:00","12:00",1.0,3.0,pauses))
        assertFalse(validRange("13:00","17:00",1.0,3.0,pauses))
    }
}
