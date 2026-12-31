package com.campusbox.hunau.feature.bus

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BusMapTest {
    @Test fun directions() {
        val bus=project(10,loop[9],180.0,10.0,null,1)!!
        val image=ImageBitmap(1200,960)
        val paint=ShuttlePaint()
        CanvasDrawScope().draw(Density(4f),LayoutDirection.Ltr,Canvas(image),Size(1200f,960f)){
            drawRect(Color(0xffeff7fc))
            repeat(12) { i ->
                val p=Offset((i%4+.5f)*size.width/4,(i/4+.5f)*size.height/3)
                if(i<8) paint.draw(this,p,bus,i*Math.PI/4,4.0,false)
                else {
                    drawLine(Color(0xff00835f),p-Offset(150f,0f),p+Offset(150f,0f),36f)
                    drawLine(Color(0xff00c28a),p-Offset(150f,0f),p+Offset(150f,0f),24f)
                    paint.draw(this,p,bus.copy(id=listOf(2,8,10,12)[i-8]),if(i%2==0) 0.0 else Math.PI,1.0,false)
                }
            }
        }
        val pixels=image.toPixelMap()
        repeat(12) { i ->
            val x=((i%4+.5f)*image.width/4).toInt()
            val y=((i/4+.5f)*image.height/3).toInt()
            assertTrue((y-image.height/8..y+image.height/8).any { pixels[x,it].green<.5f })
        }
        val dir=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        dir.resolve("shuttle-directions.png").outputStream().use {
            image.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }

    @Test fun routeBetweenStops() {
        val order=listOf(2,4,5,6,9,10,11,15,16,17,21,0)
        val buses=listOf(1,3).mapIndexed { i,index ->
            val base=project(10+i,loop[order[index]],90.0,10.0,null,0)!!
            val gap=base.remaining(order[index+1])
            base.copy(direction=1,motion=BusMotion(base.position,if(i==0) gap else 0.0,0))
        }
        val clock=mutableLongStateOf((buses.first().motion.duration*500).toLong())
        val ready=CountDownLatch(1)
        lateinit var view:ComposeView
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                view=ComposeView(activity)
                activity.setContentView(view)
                view.setContent {
                    Box(Modifier.fillMaxSize().background(Color.White).horizontalScroll(rememberScrollState())){
                        BusStations(order,1,buses,clock,3,-1){ _,_-> }
                    }
                    LaunchedEffect(Unit){ withFrameNanos {}; withFrameNanos {}; ready.countDown() }
                }
            }
            assertTrue(ready.await(5,TimeUnit.SECONDS))
            scenario.onActivity {
                val density=view.resources.displayMetrics.density
                val bitmap=android.graphics.Bitmap.createBitmap(view.width,(245*density).toInt(),android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bitmap))
                // 第一辆在第 2、3 站中间，另一辆在第 4 站。检查车顶红色号牌的实际像素。
                fun badge(x:Int):Boolean {
                    val y=(7*density).toInt()
                    return ((x-6)*density).toInt().rangeTo(((x+6)*density).toInt()).any { px ->
                        val rgb=bitmap.getPixel(px,y)
                        android.graphics.Color.red(rgb)>160 && android.graphics.Color.green(rgb)<130
                    }
                }
                assertTrue(badge(128))
                assertTrue(badge(224))
                assertFalse(badge(160))
                view.context.cacheDir.resolve("rail.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
            }
        }
    }

    @Test fun previewDragAndReset() {
        val bus=project(10,loop[9],180.0,10.0,null,1)!!
        val ready=CountDownLatch(1)
        lateinit var view:ComposeView
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                view=ComposeView(activity)
                activity.setContentView(view)
                view.setContent {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        ShuttlePreview(bus)
                        Spacer(Modifier.height(900.dp))
                    }
                    LaunchedEffect(Unit){ withFrameNanos {}; withFrameNanos {}; ready.countDown() }
                }
            }
            assertTrue(ready.await(5,TimeUnit.SECONDS))
            fun snapshot():android.graphics.Bitmap {
                SystemClock.sleep(250)
                lateinit var bitmap:android.graphics.Bitmap
                scenario.onActivity {
                    bitmap=android.graphics.Bitmap.createBitmap(view.width,(160*view.resources.displayMetrics.density).toInt(),
                        android.graphics.Bitmap.Config.ARGB_8888)
                    view.draw(android.graphics.Canvas(bitmap))
                }
                return bitmap
            }
            fun swipe(dx:Float,dy:Float) {
                val t=SystemClock.uptimeMillis()
                for(i in 0..6) {
                    scenario.onActivity {
                        val action=when(i){ 0->MotionEvent.ACTION_DOWN;6->MotionEvent.ACTION_UP;else->MotionEvent.ACTION_MOVE }
                        val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,view.width*(.5f+dx*i/6),
                            (80f+dy*i/6)*view.resources.displayMetrics.density,0)
                        view.dispatchTouchEvent(e)
                        e.recycle()
                    }
                    SystemClock.sleep(18)
                }
            }
            val start=snapshot()
            swipe(.32f,0f)
            val turned=snapshot()
            assertFalse("水平旋转",start.sameAs(turned))
            swipe(0f,-68f)
            val raised=snapshot()
            assertFalse("调整俯视角",turned.sameAs(raised))
            swipe(0f,0f)
            SystemClock.sleep(65)
            swipe(0f,0f)
            assertTrue("双击复位",start.sameAs(snapshot()))
            val dir=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            listOf(start,turned,raised).forEachIndexed { i,bitmap ->
                dir.resolve("orbit-$i.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
            }
        }
    }

    @Test fun overlapStationAndZoom() {
        val bus=project(1,loop[9],180.0,10.0,null,1)!!
        val overlap=CountDownLatch(1)
        val station=CountDownLatch(1)
        val zoom=CountDownLatch(1)
        val pan=CountDownLatch(1)
        val pinch=CountDownLatch(1)
        val moving=CountDownLatch(1)
        val animating=CountDownLatch(1)
        lateinit var clock:LongState
        val ready=CountDownLatch(1)
        var vehicles by mutableStateOf(listOf(bus,bus.copy(id=2)))
        var camera by mutableStateOf(BusCamera())
        lateinit var view:ComposeView
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                view=ComposeView(activity)
                activity.setContentView(view)
                view.setContent {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f)){
                            clock=rememberBusClock(activity.lifecycle,vehicles)
                            LaunchedEffect(vehicles) {
                                if(vehicles.singleOrNull()?.id==3) {
                                    val motion=vehicles.single().motion
                                    while(clock.longValue-motion.time<150) withFrameNanos {}
                                    animating.countDown()
                                }
                            }
                            BusMap(0,vehicles,1,0.dp,clock,camera,{
                                camera=it
                                if(it.zoom==2.0) zoom.countDown()
                                if(it.x>0) pan.countDown()
                                if(it.zoom>2.3) pinch.countDown()
                            },null,{ if(it==6) station.countDown() },{
                                if(it==listOf(1,2)) overlap.countDown()
                                if(it==listOf(3)) moving.countDown()
                            },userPoint=BusPoint(0.0,0.0))
                        }
                    }
                    LaunchedEffect(Unit){ withFrameNanos {}; withFrameNanos {}; ready.countDown() }
                }
            }
            assertTrue("地图未就绪",ready.await(5,TimeUnit.SECONDS))
            scenario.onActivity {
                val image=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(image))
                assertEquals("用户位置黄点",0xFFFFC400.toInt(),image.getPixel(view.width/2,view.width/2))
            }
            fun touch(x:Float,y:Float,end:Float=x) {
                val time=SystemClock.uptimeMillis()
                fun event(action:Int,px:Float) {
                    scenario.onActivity {
                        val e=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,view.width*px,view.width*y,0)
                        view.dispatchTouchEvent(e)
                        e.recycle()
                    }
                }
                event(MotionEvent.ACTION_DOWN,x)
                SystemClock.sleep(30)
                if(x!=end) for(i in 1..5){ SystemClock.sleep(25);event(MotionEvent.ACTION_MOVE,x+(end-x)*i/5) }
                event(MotionEvent.ACTION_UP,end)
            }
            touch(.753f,.423f)
            assertTrue("重叠车辆",overlap.await(3,TimeUnit.SECONDS))
            touch(.741f,.135f)
            assertTrue("站点",station.await(3,TimeUnit.SECONDS))
            touch(.5f,.5f)
            SystemClock.sleep(80)
            touch(.5f,.5f)
            assertTrue("双击放大",zoom.await(3,TimeUnit.SECONDS))
            touch(.8f,.5f,.2f)
            assertTrue("平移",pan.await(3,TimeUnit.SECONDS))
            val time=SystemClock.uptimeMillis()
            fun fingers(action:Int,span:Float,count:Int=2) {
                scenario.onActivity {
                    val properties=Array(count){ i -> MotionEvent.PointerProperties().apply { id=i;toolType=MotionEvent.TOOL_TYPE_FINGER } }
                    val points=Array(count){ i -> MotionEvent.PointerCoords().apply {
                        x=view.width*(.5f+span*(2*i-1)); y=view.width*.5f; pressure=1f; size=1f
                    } }
                    val event=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,count,properties,points,
                        0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    view.dispatchTouchEvent(event)
                    event.recycle()
                }
                SystemClock.sleep(35)
            }
            val second=1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
            fingers(MotionEvent.ACTION_DOWN,.12f,1)
            fingers(MotionEvent.ACTION_POINTER_DOWN or second,.12f)
            for(i in 1..6) fingers(MotionEvent.ACTION_MOVE,.12f+.025f*i)
            fingers(MotionEvent.ACTION_POINTER_UP or second,.27f)
            fingers(MotionEvent.ACTION_UP,.27f,1)
            assertTrue("双指放大",pinch.await(3,TimeUnit.SECONDS))
            scenario.onActivity {
                camera=BusCamera(4.0,bus.point.x,bus.point.y)
                vehicles=listOf(bus.copy(id=3,motion=BusMotion(bus.position,110.0,System.currentTimeMillis())))
            }
            // 低帧率模拟器中按画布的实际帧时钟取点，避免测试线程调度延迟导致点到未来位置。
            assertTrue("收到车辆动画帧",animating.await(4,TimeUnit.SECONDS))
            scenario.onActivity {
                val motion=vehicles.single().motion
                assertTrue(motion.active(clock.longValue))
                val p=alongLoop(motion.at(clock.longValue))
                val x=view.width*(.5f+((p.x-bus.point.x)*.004).toFloat())
                val y=view.width*(.5f-((p.y-bus.point.y)*.004).toFloat())
                val start=SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                    val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,y,0)
                    view.dispatchTouchEvent(e)
                    e.recycle()
                }
            }
            assertTrue("移动中点车",moving.await(3,TimeUnit.SECONDS))
        }
    }

    @Test fun stoppedOfflineAndExpired() {
        val bus=project(1,loop[9],180.0,10.0,null,1000)!!
        val sample="""{"data":{"gps_data":[{"bus_id":1,"age":1,"status":2}]}}"""
        assertTrue(decodeBuses(sample,listOf(bus),2000).single().parked)
        assertTrue(decodeBuses(sample,listOf(bus),61000).isEmpty())
        val missing="""{"data":{"gps_data":[]}}"""
        val frozen=decodeBuses(missing,listOf(bus),2000).single()
        assertTrue(frozen.waiting)
        assertNull(frozen.nextStop)
        val live="""{"data":{"gps_data":[{"bus_id":1,"age":1,"status":1,"lat":28.18054,"lng":113.085045}]}}"""
        assertTrue(decodeBuses(missing,listOf(frozen),60999).single().waiting)
        assertTrue(decodeBuses(missing,listOf(frozen),61000).isEmpty())
        val paused=decodeBuses(missing,listOf(frozen.suspendTracking(3000)),5000)
        val aligned=decodeBuses(live,paused,6000).single()
        assertFalse(aligned.syncOnFix)
        // 恢复定位时从冻结帧平滑追赶，最多两秒到达新位置。
        assertEquals(frozen.motion.at(6000),aligned.motion.at(6000),0.001)
        assertEquals(aligned.position,aligned.motion.at(8000),0.001)
        val resumed=decodeBuses(live,listOf(frozen),125000).single()
        assertFalse(resumed.waiting)
        assertEquals(resumed.position,resumed.motion.at(125000),0.001)
        assertFalse(resumed.motion.active(125000))
        val offline=sample.replace("\"gps_data\"","\"offline_buses\":[1],\"gps_data\"")
        assertTrue(decodeBuses(offline,listOf(bus),2000).single().waiting)
    }
}
