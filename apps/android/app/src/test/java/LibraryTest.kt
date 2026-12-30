package com.campusbox.hunau.feature.library

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    @Test fun edgeSeatStaysCenteredWhileOrbitingAndResizing(){
        val bank=MeshBank(java.io.File("src/main/assets/library.bin").readBytes())
        val seats=listOf(Cell(1,1,"A"),Cell(64,1,"B"),Cell(64,40,"C"),Cell(1,40,"D"))
        val map=Layout(seats,64,40)
        for(corridor in listOf(false,true))for(seat in seats){
            val base=Frame(bank,map,Camera(-.22f,.94f),360,240,corridor,false,0)
            val focused=base.focused(seat,70f/base.scale)
            for(i in 0..24){
                val cam=focused.copy(yaw=i*6.283185f/24,pitch=listOf(.48f,.94f,1.54f)[i%3])
                val frame=base.copy(camera=cam,height=if(i%2==0)240 else 720)
                val p=frame.seat(seat)
                assertEquals(frame.width/2f,p.x,.01f)
                assertEquals(frame.height/2f,p.y,.01f)
                assertEquals(seat,frame.hit(p))
                assertTrue(frame.instances()[3].isNotEmpty())
            }
        }
    }
    @Test fun panningMovesOrbitPivotAndZoomKeepsIt(){
        val bank=MeshBank(java.io.File("src/main/assets/library.bin").readBytes())
        val seat=Cell(20,20,"A")
        val base=Frame(bank,Layout(listOf(seat),40,40),Camera(.9f,.7f),400,300,false,false,0)
        val f=base.copy(camera=base.focused(seat,12f))
        val drag=androidx.compose.ui.geometry.Offset(24f,-32f)
        val moved=f.copy(camera=f.dragged(drag,12f))
        assertEquals(224f,moved.seat(seat).x,.01f)
        assertEquals(118f,moved.seat(seat).y,.01f)
        val cam=moved.dragged(androidx.compose.ui.geometry.Offset.Zero,14f).copy(yaw=2.8f,pitch=1.3f)
        val p=f.copy(camera=cam).point(cam.pivot.x,cam.pivotHeight,cam.pivot.y)
        assertEquals(200f,p.x,.01f)
        assertEquals(150f,p.y,.01f)
    }
    @Test fun windowsOnlyAcrossDoors(){
        val room=(1..9).flatMap { x -> (1..9).filter { y -> x==1 || x==9 || y==1 || y==9 }
            .map { y -> Cell(x,y,label="设施") } } + Cell(5,5,"01") + Cell(6,6,label="柱")
        for(vertical in listOf(false,true))for(side in listOf(1,9)){
            fun axis(c:Cell)=if(vertical)c.x else c.y
            fun along(c:Cell)=if(vertical)c.y else c.x
            val input=room.filterNot { axis(it)==side && along(it) in listOf(3,6) }
            val result=roomBoundary(input,9,9)
            assertEquals(2,result.count { it.label=="门" && axis(it)==side })
            assertEquals(5,result.count { it.label=="窗" && axis(it)==10-side && (kotlin.math.abs(kotlin.math.sin(it.wall!!.turn))>.5f)==vertical })
            assertEquals(5,result.count { it.label=="窗" })
            assertTrue(Cell(5,5,"01") in result && Cell(6,6,label="柱") in result)
        }
        val sparse=room.filterNot { it.y==1 && it.x in 2..7 }
        assertFalse(roomBoundary(sparse,9,9).any { it.label=="门" || it.label=="窗" })
        assertEquals(room,roomBoundary(room,0,0))
        assertFalse(roomBoundary(room,9,9).any { it.label=="窗" })
    }
    @Test fun insetWallsWithMissingCornersAndDuplicateFixturesReachRenderer(){
        val fixtures=buildList {
            for(x in 4..12){
                if(x !in 7..8)add(Cell(x,3,label="设施"))
                add(Cell(x,11,label="设施"))
            }
            for(y in 4..10){
                add(Cell(3,y,label="设施"))
                add(Cell(13,y,label="设施"))
            }
            add(Cell(5,3,label="设施"))
            add(Cell(7,6,label="设施"))
            add(Cell(7,6,"01"))
        }
        val layout=Layout(roomBoundary(fixtures,17,14),17,14)
        assertTrue(layout.valid)
        assertEquals("01",layout.seats.single().num)
        assertEquals(1,layout.cells.count { it.y==3 && it.label=="双开门" })
        assertEquals(5,layout.cells.count { it.y==11 && it.label=="窗" })
        val bank=MeshBank(java.io.File("src/main/assets/library.bin").readBytes())
        val frame=Frame(bank,layout,Camera(),800,800,false,true,0)
        for(simple in listOf(false,true)){
            val groups=frame.instances(simple)
            assertEquals(1,groups[6].size/4)
            assertEquals(5,groups[5].size/4)
            assertEquals(33,groups[4].size/4)
            assertTrue(groups[10].isEmpty())
        }
    }
    @Test fun unpairedWallDoesNotRequireOppositeCorners(){
        val edge=(2..10).filter { it!=6 }.map { Cell(3,it,label="设施") }
        val result=roomBoundary(edge+Cell(6,6,"01"),14,14)
        assertEquals(8,result.count { it.label=="墙" })
        assertTrue(result.any { it.x==3 && it.y==6 && it.label=="门" && kotlin.math.abs(kotlin.math.sin(it.wall!!.turn))>.5f })
        assertFalse(result.any { it.label=="窗" })
    }
    @Test fun diagonalCornersAndWholeWallVisibility(){
        val raw=buildList {
            for(i in 0 until 8){
                if(i!=3)add(Cell(1+i,9-i,label="设施"))
                add(Cell(9+i,1+i,label="设施"))
                add(Cell(17-i,9+i,label="设施"))
                add(Cell(9-i,17-i,label="设施"))
            }
            add(Cell(9,9,"01"))
        }
        val cells=roomBoundary(raw,17,17)
        assertFalse(cells.any { it.label=="设施" })
        val sides=cells.filter { it.wall!=null }.groupBy { it.wall!!.turn }
        assertEquals(4,sides.size)
        for(side in sides.values){
            assertEquals(9,side.size)
            assertEquals(8*kotlin.math.sqrt(2.0),side.sumOf { it.wall!!.width.toDouble() },.001)
        }
        assertEquals(listOf("墙","窗","窗","墙","窗","墙","窗","窗","墙"),
            sides.values.single { s->s.any { it.label=="窗" } }.map { it.label })
        val bank=MeshBank(java.io.File("src/main/assets/library.bin").readBytes())
        val layout=Layout(cells,17,17)
        for(simple in listOf(false,true))for(yaw in listOf(0f,.6f,.9f,1.9f,3.14f,4.8f)){
            val groups=Frame(bank,layout,Camera(yaw=yaw),800,800,false,false,0).instances(simple)
            val counts=listOf(4,5,6,11).flatMap { groups[it].chunked(4) }.groupingBy { it[3] }.eachCount()
            assertEquals(2,counts.size)
            assertTrue(counts.values.all { it==9 })
            assertTrue(groups[10].isEmpty())
            if(yaw==0f){ assertEquals(4,groups[11].size);assertTrue(groups[5].isEmpty()) }
            if(yaw==3.14f){ assertEquals(20,groups[5].size);assertTrue(groups[11].isEmpty()) }
        }
    }
    @Test fun recessedWallWithDoorGaps(){
        // 截图中的墙从外沿向内折两格，在内侧断开，随后回到外沿。
        val bank=MeshBank(java.io.File("src/main/assets/library.bin").readBytes())
        for(gap in listOf(1,2,3,4,5,10)){
            val outline=buildList {
                for(x in 1..31){
                    if(x !in 6..21)add(Cell(x,1,label="设施"))
                    if(x in 5..22 && x !in 8 until 8+gap)add(Cell(x,3,label="设施"))
                    add(Cell(x,16,label="设施"))
                }
                for(x in listOf(5,22))add(Cell(x,2,label="设施"))
                for(y in 2..15)for(x in listOf(1,31))add(Cell(x,y,label="设施"))
                add(Cell(14,9,"01"))
            }
            for(transpose in listOf(false,true)){
                val input=if(transpose)outline.map { it.copy(x=it.y,y=it.x) } else outline
                val cells=roomBoundary(input,31,31)
                assertFalse(cells.any { it.label=="设施" })
                assertFalse(cells.any { (if(transpose)it.y else it.x) in 6..21 && (if(transpose)it.x else it.y)==1 })
                val doors=cells.filter { "门" in it.label }
                assertTrue(doors.all { (if(transpose)it.x else it.y)==3 })
                assertEquals(gap/2,doors.count { it.label=="双开门" && it.wall!!.width==2f })
                assertEquals(gap%2,doors.count { it.label=="门" && it.wall!!.width==1f })
                val windows=cells.filter { (if(transpose)it.x else it.y)==16 && it.label=="窗" }
                val runs=windows.map { if(transpose)it.y else it.x }.sorted()
                assertTrue(runs.zipWithNext().any { (a,b)->b-a==3 })
                assertTrue(runs.windowed(3).any { it.last()-it.first()==2 })
                val frame=Frame(bank,Layout(cells,31,31),Camera(),800,800,false,true,0)
                val groups=frame.instances()
                assertTrue(groups[10].isEmpty())
                assertEquals(gap/2,groups[6].size/4)
                assertEquals(gap%2,groups[11].size/4)
            }
        }
    }
    @Test fun recessedCornerIsNotADoor(){
        val outline=buildList {
            for(x in 1..13){
                add(Cell(x,if(x in 6..8)5 else 1,label="设施"))
                add(Cell(x,12,label="设施"))
            }
            for(y in 2..5)for(x in listOf(5,9))add(Cell(x,y,label="设施"))
            for(y in 2..11)for(x in listOf(1,13))add(Cell(x,y,label="设施"))
            add(Cell(7,9,"01"))
        }
        val cells=roomBoundary(outline,13,12)
        assertTrue(cells.filter { it.num.isEmpty() }.all { it.label=="墙" })
        assertEquals(2,cells.count { it.x==5 && it.y==5 })
        assertEquals(2,cells.count { it.x==9 && it.y==5 })
    }
    @Test fun stairStepsAreOneSlopingFace(){
        val raw=buildList {
            for(i in 0..8){
                add(Cell(i+2,2+i/2,label="设施"))
                add(Cell(i+2,10+i/2,label="设施"))
            }
            for(y in 3..9){add(Cell(2,y,label="设施"));add(Cell(10,y+4,label="设施"))}
            add(Cell(6,8,"01"))
        }
        val cells=roomBoundary(raw,12,16)
        assertFalse(cells.any { it.label=="设施" || it.label=="门" })
        assertEquals(4,cells.mapNotNull { it.wall?.turn }.distinct().size)
    }
    @Test fun timeStepsAndFallback(){
        val slot=Slot("","08:30","10:30")
        assertEquals("09:00",plusMinutes(slot.start,30))
        assertNull(plusMinutes("23:30",30))
        assertEquals("11:30",shiftedSlot(slot,"09:30",listOf("10:00","11:30")).end)
        assertEquals("10:00",shiftedSlot(slot,"09:30",listOf("10:00")).end)
    }
    @Test fun structuredCatalogDetail(){
        val doc=org.jsoup.Jsoup.parse("""<div class=catalog><p>作者：匿名</p><p>原始说明</p></div>
            <div class=tableLib><div class=tableCon><table><tr><th>馆藏地</th><th>状态</th></tr>
            <tr><td>一楼</td><td>可借</td></tr><tr><td>三楼</td><td>借出</td></tr>
            <tr><td colspan=2>备注</td></tr></table></div></div>""")
        val detail=bookDetail(doc)
        assertEquals(listOf("作者" to "匿名","" to "原始说明"),detail.fields)
        assertEquals("状态" to "可借",detail.copies[0][1])
        assertEquals("馆藏地" to "三楼",detail.copies[1][0])
        assertEquals("" to "备注",detail.copies.last().single())
        assertThrows(IllegalStateException::class.java){bookDetail(org.jsoup.Jsoup.parse(""))}
    }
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
