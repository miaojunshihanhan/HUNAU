package com.campusbox.hunau.feature.bus

import com.campusbox.hunau.feature.survey.*

import org.junit.Assert.*
import org.junit.Test

class SurveyBusTest {
    private val required = Question("q","日期",true,false,"3",emptyList(),emptyList())
    @Test fun surveyRecoversFromTransientReads() = kotlinx.coroutines.test.runTest {
        var calls=0
        val result=readSurvey {
            when(++calls) {
                1 -> throw com.campusbox.hunau.core.network.ServiceHttpError(503)
                2 -> throw org.json.JSONException("问卷题目不完整")
                else -> "ok"
            }
        }
        assertEquals("ok",result)
        assertEquals(3,calls)
        calls=0
        val failure=runCatching { readSurvey<Unit> { calls++;throw com.campusbox.hunau.core.session.SessionExpired() } }
        assertTrue(failure.exceptionOrNull() is com.campusbox.hunau.core.session.SessionExpired)
        assertEquals(1,calls)
    }

    @Test fun datesAndPhone() {
        assertFalse(required.valid(emptyList()))
        assertFalse(required.valid(listOf("2025-02-29")))
        assertTrue(required.valid(listOf("2024-02-29")))
        assertFalse(required.copy(kind="2").valid(listOf("abc")))
        assertTrue(required.copy(kind="2").valid(listOf("00000000")))
    }
    @Test fun optionsAndStatus() {
        val q=required.copy(kind="",multi=true,choices=listOf("a" to "甲","b" to "乙"))
        assertTrue(q.valid(listOf("a","b")))
        assertFalse(q.valid(listOf("c")))
        val row=SurveyRow("id","问卷","","2000-01-01 00:00:00",false)
        assertEquals(3,row.status)
        assertEquals(2,row.copy(done=true).status)
        assertTrue(row.copy(done=true).expired)
        val submitted = row.copy(done=true, end="2099-12-31 23:59:59")
        assertEquals(2,submitted.status)
        assertFalse(submitted.expired)
        assertEquals(1,row.copy(end="").status)
    }
    @Test fun campusAndOffRoute() {
        assertEquals(9,nearest(devicePoint(28.185118,113.079127)))
        assertNull(project(1,BusPoint(0.0,0.0),90.0,8.0,null,1))
    }
    @Test fun directionAndArrival() {
        val bus=project(1,loop[9],180.0,10.0,null,1)!!
        assertEquals(1,bus.direction)
        assertEquals(1,bus.eta(10))
        assertTrue(bus.eta(6)>bus.eta(10))
        assertEquals(-1,project(1,loop[9],0.0,10.0,null,1)!!.direction)
    }
    @Test fun wrapAround(){
        val last=project(2,loop.last(),Double.NaN,0.0,null,1)!!
        assertEquals(1,project(2,loop.first(),Double.NaN,0.0,last,10001)!!.direction)
    }

    @Test fun followRouteAcrossSeamAndRetarget() {
        val start=BusMotion(loopLength-10)
        val motion=start.to(10.0,100)
        assertEquals(20.0,motion.delta,0.001)
        val half=100+(motion.duration*500).toLong()
        assertEquals(0.0,alongLoop(motion.at(half)).distance(loop.first()),0.005)
        val changed=motion.to(25.0,half)
        assertEquals(motion.at(half),changed.at(half),0.001)
        assertEquals(25.0,changed.at(12000),0.001)
        assertFalse(changed.active(12000))
        assertEquals(-20.0,BusMotion(10.0).to(loopLength-10,0).delta,0.001)
        assertEquals(0.0,BusMotion(0.0).to(1.49,0).delta,0.0)
        val fast=BusMotion(0.0).to(121.0,0)
        assertEquals(0.0,fast.at(0),1e-6)
        assertEquals(60.5,fast.at(1000),1e-6)
        assertEquals(121.0,fast.at(2000),1e-6)
        assertTrue(BusMotion(0.0).to(60.0,0).active(0))
    }

    @Test fun signalLossAndBoundedRecovery() {
        val start=project(1,loop[9],180.0,8.0,null,0)!!
        val bus=project(1,alongLoop(start.position+40),180.0,8.0,start,3000)!!
        for(direction in listOf(1,-1)) {
            val frozen=start.copy(direction=direction).hold(5000)
            val target=alongLoop(start.position+direction*loopLength*.65)
            val travel=project(1,target,Double.NaN,0.0,frozen,15000)!!
            assertEquals(frozen.motion.start,travel.motion.at(15000),.001)
            assertEquals(travel.position,travel.motion.at(17000),.001)
            assertFalse(travel.motion.active(17000))
        }
        val paused=bus.suspendTracking(5000).hold(7000)
        assertFalse(paused.expired(62999))
        assertTrue(paused.expired(63000))
        val aligned=project(1,alongLoop(bus.position+10),0.0,8.0,paused,9000)!!
        assertEquals(paused.motion.start,aligned.motion.at(9000),1e-6)
        assertEquals(aligned.position,aligned.motion.at(11000),1e-6)
        assertFalse(aligned.syncOnFix)
        assertTrue(project(1,alongLoop(aligned.position+12),0.0,8.0,aligned,12000)!!.motion.active(12000))
        val held=bus.hold(5000)
        assertNull(held.nextStop)
        assertEquals(bus.motion.at(5000),held.motion.at(15000),1e-6)
        val resumed=project(1,alongLoop(bus.position+10),0.0,8.0,held,15000)!!
        assertFalse(resumed.waiting)
        assertEquals(1,resumed.direction)
        val motion=resumed.motion
        assertEquals(held.motion.start,motion.at(15000),1e-6)
        assertEquals(0.0,motion.velocity(15000),1e-6)
        assertEquals(resumed.position,motion.at(17000),1e-6)
        val repeated=project(1,resumed.point,0.0,8.0,resumed,15500)!!
        assertSame(motion,repeated.motion)
        assertTrue(motion.velocity(16000)>7.5)
        for(offset in listOf(20.0,-20.0,3.0)) {
            val target=motion.at(16000)+offset
            val update=motion.to(target,16000)
            assertEquals(motion.velocity(16000),update.velocity(16000),1e-6)
            assertEquals(motion.at(16000),update.at(16000),1e-6)
            assertEquals(if(offset==3.0) 0.4 else 1.0,update.duration,1e-6)
            assertEquals(target,update.at(17000),1e-6)
            assertEquals(0.0,update.velocity(17000),1e-6)
        }
    }

    @Test fun labelsExpandWithZoom() {
        assertEquals(5,labelStops(5,.72).first())
        assertTrue(labelStops(9,1.0).size<labelStops(9,1.5).size)
        assertEquals(stops.keys,labelStops(9,4.0).toSet())
    }

    @Test fun parkedUnknownAndResumed() {
        val first=project(3,loop[0],Double.NaN,0.0,null,1000)!!
        assertNull(first.nextStop)
        val moving=project(3,loop[1],Double.NaN,0.0,first,4000)!!
        assertTrue(moving.motion.active(4000))
        assertEquals(2,moving.nextStop)
        val parked=moving.park(5000)
        assertEquals(4000L,parked.moved)
        assertFalse(parked.motion.active(5000))
        val resumed=project(3,alongLoop(moving.position+18),Double.NaN,0.0,parked,8000)!!
        assertFalse(resumed.parked)
        // 停车时画面还没到上次上报位置，实际偏差已超过 60 米。
        assertEquals(parked.motion.start,resumed.motion.at(8000),1e-6)
        assertEquals(resumed.position,resumed.motion.at(10000),1e-6)
        val close=project(3,alongLoop(moving.position+5),Double.NaN,0.0,parked,8000)!!
        assertTrue(close.motion.active(8000))
        assertEquals(-1.0,kotlin.math.cos(busAngle(0.0,1)-busAngle(0.0,-1)),1e-6)
    }

    @Test fun pinchAnchorAndVisibleTiles() {
        fun view(camera:BusCamera)=BusViewport(camera,400.0,380.0,30.0)
        val initial=view(BusCamera())
        val zoom=view(initial.change(120.0,110.0,13.0,-6.0,2.0))
        assertEquals((120-initial.originX)/initial.scale,(133-zoom.originX)/zoom.scale,1e-6)
        assertEquals((110-initial.originY)/initial.scale,(104-zoom.originY)/zoom.scale,1e-6)
        val max=view(zoom.change(200.0,205.0,0.0,0.0,9.0))
        val min=view(max.change(200.0,205.0,0.0,0.0,0.01))
        assertEquals(4.0,max.camera.zoom,0.0)
        assertEquals(.72,min.camera.zoom,0.0)
        listOf(min,zoom,max).forEachIndexed { i,v ->
            assertTrue(v.tiles.all { it.level==16+i })
            assertTrue(v.pixelX(v.tiles.first().x)<=0 && v.pixelY(v.tiles.first().y)<=0)
            assertTrue(v.pixelX(v.tiles.last().x+1)>=400 && v.pixelY(v.tiles.last().y+1)>=380)
        }
    }

    @Test fun mapKeepsMovingBusThroughDirectionChanges() {
        var bus=project(1,loop[9],180.0,12.0,null,0)!!
        val start=bus.position
        assertEquals(1f,bus.copy(direction=0).mapOpacity(1))
        for((i,d) in listOf(20,10,-10,0,20).withIndex()) {
            val now=(i+1)*500L
            val before=bus.motion
            bus=project(1,alongLoop(start+d),0.0,8.0,bus,now)!!
            val reverse=i in 2..3
            assertEquals(if(reverse) 0.6f else 1f,bus.mapOpacity(1))
            assertEquals(if(reverse) 1f else 0.6f,bus.mapOpacity(-1))
            assertEquals(before.at(now),bus.motion.at(now),1e-6)
            assertEquals(before.velocity(now),bus.motion.velocity(now),1e-6)
        }
    }

    @Test fun headingFlipsAndGpsJitterDoNotReverseTheBus() {
        var bus=project(1,loop[9],180.0,12.0,null,0)!!
        val start=bus.position
        // 同一南行路段，航向在 0° 和 180° 间跳变，穿插停车及反向漂移。
        for((index,d) in listOf(2,4,6,8,-12,10,12,-18,-18,15).withIndex()){
            bus=project(1,alongLoop(start+d),if(index%2==0) 0.0 else 180.0,10.0,bus,(index+1)*3000L)!!
            assertEquals(1,bus.direction)
            assertTrue(bus.motion.delta>=0)
        }
        assertEquals(start+15,bus.position,.001)
        val candidate=project(1,alongLoop(start-4),0.0,8.0,bus,33000)!!
        assertEquals(1,candidate.direction)
        assertEquals(0.0,candidate.park(33000).reverseMeters,0.0)
        val reversed=project(1,alongLoop(start-16),0.0,8.0,candidate,36000)!!
        assertEquals(-1,reversed.direction)
        assertEquals(-1,project(1,alongLoop(start-18),180.0,10.0,reversed,39000)!!.direction)
    }

    @Test fun stationStripTracksRealProgressBothWays() {
        val cw=listOf(2,4,5,6,9,10,11,15,16,17,21,0)
        val ccw=listOf(2)+cw.drop(1).reversed()
        val forward=BusRail(cw,1)
        val reverse=BusRail(ccw,-1)
        fun pos(i:Int)=project(1,loop[i],Double.NaN,0.0,null,0)!!.position
        val a=pos(9)
        val b=pos(10)
        assertEquals(4.0,forward.indexAt(a+3),1e-6)
        for(f in listOf(.25,.50,.75)) {
            val midway=a+(b-a)*f
            assertEquals(4+f,forward.indexAt(midway),1e-6)
            assertEquals(8-f,reverse.indexAt(midway),1e-6)
        }
        val seam=(pos(21)+loopLength)/2
        assertEquals(10.5,forward.indexAt(seam),1e-6)
        assertEquals(1.5,reverse.indexAt(seam),1e-6)
        assertEquals(12.0,forward.indexAt(pos(2)-2),1e-6)
        assertEquals(.5,forward.indexAt((pos(2)+pos(4))/2),1e-6)
        val motion=BusMotion(a,100.0,0)
        assertEquals(4+50/(b-a),forward.indexAt(motion.at((motion.duration*500).toLong())),1e-4)
    }

    @Test fun previewOrbitIsIndependentAndBounded() {
        val view=ShuttleOrbit()
        assertEquals(view.yaw-2*Math.PI,view.drag(1f,0f).yaw,1e-6)
        assertEquals(view.yaw-Math.PI/2,view.drag(.25f,0f).yaw,1e-6)
        assertEquals(view.yaw+Math.PI/2,view.drag(-.25f,0f).yaw,1e-6)
        assertEquals(.32f,view.drag(0f,-2f).tilt,.001f)
        assertEquals(.88f,view.drag(0f,2f).tilt,.001f)
    }
}
