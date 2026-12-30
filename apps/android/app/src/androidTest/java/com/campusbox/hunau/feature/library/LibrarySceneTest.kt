package com.campusbox.hunau.feature.library

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LibrarySceneTest {
    @Test fun composeDragTapAndResume(){
        val map=mutableStateOf<Layout?>(null)
        val selected=LinkedBlockingQueue<String>()
        val focus=mutableStateOf("")
        lateinit var host:ComposeView
        fun texture(v:View):LibraryTexture? {
            if(v is LibraryTexture)return v
            if(v is ViewGroup)for(i in 0 until v.childCount)texture(v.getChildAt(i))?.let {return it}
            return null
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { a->
                host=ComposeView(a)
                host.setContent {
                    LibraryScene(map.value,"测试",1,false,true,true,"",focus.value,false,{}, {selected.offer(it)},Modifier.fillMaxSize())
                }
                a.setContentView(host)
            }
            fun pixels():Int {
                var hash=0
                scenario.onActivity {
                    val image=texture(host)!!.getBitmap(120,180)!!
                    val p=IntArray(120*180)
                    image.getPixels(p,0,120,0,0,120,180)
                    assertTrue(p.count {it ushr 24>0}>100)
                    hash=p.contentHashCode()
                }
                return hash
            }
            fun touch(drag:Boolean) {
                val start=SystemClock.uptimeMillis()
                fun send(action:Int,x:Float) {
                    scenario.onActivity {
                        val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,host.width*x,host.height*.5f,0)
                        host.dispatchTouchEvent(event)
                        event.recycle()
                    }
                    Thread.sleep(22)
                }
                send(MotionEvent.ACTION_DOWN,.5f)
                if(drag)for(i in 1..8) send(MotionEvent.ACTION_MOVE,.5f+i*.04f)
                send(MotionEvent.ACTION_UP,if(drag).82f else .5f)
            }
            Thread.sleep(1500)
            val first=pixels()
            touch(true)
            Thread.sleep(500)
            assertNotEquals(first,pixels())
            scenario.onActivity { map.value=Layout(listOf(Cell(1,1,"001")),1,1) }
            Thread.sleep(1400)
            pixels()
            touch(false)
            assertEquals("001",selected.poll(2,TimeUnit.SECONDS))
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            Thread.sleep(1200)
            pixels()
            // 放大右下角座位后拖动约 60°，真实纹理仍应有内容，中心点击仍命中同一座位。
            scenario.onActivity {
                map.value=Layout(listOf(Cell(64,40,"edge")),64,40)
                focus.value="edge"
            }
            Thread.sleep(700)
            pixels()
            touch(false)
            assertEquals("edge",selected.poll(2,TimeUnit.SECONDS))
            Thread.sleep(500)
            touch(true)
            Thread.sleep(500)
            pixels()
            touch(false)
            assertEquals("edge",selected.poll(2,TimeUnit.SECONDS))
        }
    }
    @Test fun nativeFramesAndPicking(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val bank=MeshBank(ctx.assets.open("library.bin").use {it.readBytes()})
        val rows=(1..6).flatMap { x->(1..5).map { y->Cell(x,y,"$x-$y") } }
        val map=Layout(rows,6,5)
        val events=LinkedBlockingQueue<Boolean>()
        lateinit var view:LibraryTexture
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { a->
                view=LibraryTexture(a){events.offer(it)}
                a.setContentView(view)
            }
            val limit=SystemClock.elapsedRealtime()+5000
            while(!view.isAvailable && SystemClock.elapsedRealtime()<limit)Thread.sleep(50)
            assertTrue(view.isAvailable)
            var prior=0
            for(i in 0..3){
                val f=Frame(bank,if(i<2)null else map,Camera(i*.67f,.8f),view.width,view.height,false,false,0)
                for(c in f.map?.seats.orEmpty())assertEquals(c,f.hit(f.seat(c)))
                events.clear()
                scenario.onActivity {view.show(f)}
                assertEquals(true,events.poll(5,TimeUnit.SECONDS))
                scenario.onActivity {
                    val image=view.getBitmap(180,240)!!
                    val pixels=IntArray(180*240)
                    image.getPixels(pixels,0,180,0,0,180,240)
                    assertTrue(pixels.count {it ushr 24>0}>300)
                    assertNotEquals(prior,pixels.contentHashCode())
                    prior=pixels.contentHashCode()
                }
            }
            scenario.onActivity {view.dispose()}
        }
    }
}
