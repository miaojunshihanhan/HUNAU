package com.campusbox.hunau.feature.leave

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.roundToInt

private fun BusViewport.pt(p:BusPoint)=Offset((originX+p.x*scale).toFloat(),(originY-p.y*scale).toFloat())

internal fun Shuttle.mapOpacity(direction:Int)=if(this.direction == -direction) 0.6f else 1f

@Composable
internal fun rememberBusClock(lifecycle:Lifecycle,vehicles:List<Shuttle>):LongState {
    val clock=remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle,vehicles) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            clock.longValue=System.currentTimeMillis()
            while(vehicles.any { it.motion.active(clock.longValue) }) {
                withFrameNanos { clock.longValue=System.currentTimeMillis() }
            }
        }
    }
    return clock
}

@Composable
internal fun BoxScope.BusMap(stop:Int,vehicles:List<Shuttle>,direction:Int,top:Dp,clock:LongState,
    camera:BusCamera,move:(BusCamera)->Unit,selected:Int?,selectStop:(Int)->Unit,selectBuses:(List<Int>)->Unit,userPoint:BusPoint?=null) {
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val inset=with(LocalDensity.current){top.toPx().toDouble()}
    val view=remember(camera,bounds,inset) {
        BusViewport(camera,bounds.width.toDouble(),bounds.height.toDouble(),inset)
    }
    // 手势跨越多帧和轮询周期，避免用旧坐标判定点击或在缩放途中重启识别器。
    val current by rememberUpdatedState(view)
    val fleet by rememberUpdatedState(vehicles)
    Box(Modifier.matchParentSize().clipToBounds().background(Color(0xffeff7fc)).onSizeChanged { bounds=it }
        .pointerInput(Unit) {
            detectTransformGestures { center,pan,zoom,_ ->
                move(current.change(center.x.toDouble(),center.y.toDouble(),pan.x.toDouble(),pan.y.toDouble(),zoom.toDouble()))
            }
        }.pointerInput(Unit) {
            // 等待双击识别期间车辆还在移动，必须按手指落下那一帧命中。
            var hits=emptyList<Int>()
            detectTapGestures(onDoubleTap={ move(current.change(it.x.toDouble(),it.y.toDouble(),0.0,0.0,2.0)) },
                onPress={ tap ->
                    val radius=24.dp.toPx()
                    hits=fleet.filter {
                        val d=current.pt(alongLoop(it.motion.at(clock.longValue)))-tap
                        abs(d.x)<=radius && abs(d.y)<=radius
                    }.map { it.id }
                },
                onTap={ tap ->
                    val radius=24.dp.toPx()
                    if(hits.isNotEmpty()) selectBuses(hits)
                    else stops.keys.minBy { (current.pt(loop[it])-tap).getDistance() }.let {
                        if((current.pt(loop[it])-tap).getDistance()<=radius) selectStop(it)
                    }
                })
        }) {
        if(bounds.width>0) {
            BusTiles(view)
            BusRoute(view,stop,direction,top,userPoint)
            val model=remember { ShuttlePaint() }
            Canvas(Modifier.matchParentSize()) {
                val now=clock.longValue
                vehicles.forEach { bus ->
                    val pos=bus.motion.at(now)
                    val p=view.pt(alongLoop(pos))
                    if(p.x in -28.dp.toPx()..size.width+28.dp.toPx() && p.y in -28.dp.toPx()..size.height+28.dp.toPx()) {
                        // 整车合成后再淡化，避免车窗等重叠部件叠加不透明度。
                        val alpha=bus.mapOpacity(direction)
                        val canvas=drawContext.canvas.nativeCanvas
                        val radius=48.dp.toPx()
                        if(alpha<1f) canvas.saveLayerAlpha(p.x-radius,p.y-radius,p.x+radius,p.y+radius,(alpha*255).roundToInt())
                        model.draw(this,p,bus,busAngle(pos,bus.direction),camera.zoom,bus.id==selected)
                        if(alpha<1f) canvas.restore()
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.BusTiles(view:BusViewport){
    val images=remember { mutableStateMapOf<BusTile,ImageBitmap>() }
    val cache=remember { android.util.LruCache<BusTile,ImageBitmap>(32) }
    // 每个可见瓦片只有一个任务，移出视口时取消在途请求，回滚时优先读内存。
    view.tiles.forEach { tile ->
        key(tile) {
            DisposableEffect(Unit) { onDispose { images.remove(tile) } }
            LaunchedEffect(Unit) {
                cache.get(tile)?.let { images[tile]=it; return@LaunchedEffect }
                while(isActive) {
                    try {
                        val data=fetchBus(tile.url)
                        val image=withContext(Dispatchers.Default) {
                            BitmapFactory.decodeByteArray(data,0,data.size).asImageBitmap()
                        }
                        cache.put(tile,image)
                        images[tile]=image
                        break
                    } catch(e:CancellationException){ throw e }
                    catch(_:Exception){ delay(15000) }
                }
            }
        }
    }
    Canvas(Modifier.matchParentSize()){
        val side=view.side.roundToInt()+1
        view.tiles.forEach { tile ->
            images[tile]?.let { image ->
                drawImage(image,dstOffset=IntOffset(view.pixelX(tile.x).roundToInt(),view.pixelY(tile.y).roundToInt()),
                    dstSize=IntSize(side,side),alpha=.72f)
            }
        }
    }
    Text(if(images.isEmpty()) "线路示意" else "© 高德地图",Modifier.align(Alignment.BottomStart).padding(6.dp),color=Color.DarkGray,fontSize=10.sp)
}

@Composable
private fun BoxScope.BusRoute(view:BusViewport,stop:Int,direction:Int,top:Dp,userPoint:BusPoint?) {
    val color=Color(0xff00835f)
    Canvas(Modifier.matchParentSize()){
        val path=Path().apply {
            loop.forEachIndexed { i,p -> val q=view.pt(p);if(i==0) moveTo(q.x,q.y) else lineTo(q.x,q.y) }
            close()
        }
        drawPath(path,color,style=androidx.compose.ui.graphics.drawscope.Stroke(9.dp.toPx(),join=StrokeJoin.Round))
        drawPath(path,Color(0xff00c28a),style=androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx(),join=StrokeJoin.Round))
        loop.indices.forEach { i ->
            val a=view.pt(loop[i])
            val b=view.pt(loop[(i+1)%loop.size])
            val d=(b-a)*direction.toFloat()
            if(d.getDistance()>34.dp.toPx()){
                val m=(a+b)/2f
                rotate(Math.toDegrees(kotlin.math.atan2(d.y,d.x).toDouble()).toFloat(),m){
                    translate(m.x-center.x,m.y-center.y){ drawBusArrow() }
                }
            }
        }
        val paint=android.graphics.Paint(1).apply { textSize=12.dp.toPx();isFakeBoldText=true }
        stops.keys.forEach { i ->
            val p=view.pt(loop[i])
            drawCircle(Color.Black,5.dp.toPx(),p)
            drawCircle(Color.White,3.5.dp.toPx(),p)
        }
        // 选中站先排版，随后按缩放级别加入沿线站点。避让按钮、站点及已画出的文字。
        val gap=12.dp.toPx()
        val controls=android.graphics.RectF(size.width-122.dp.toPx(),size.height-64.dp.toPx(),size.width,size.height)
        val occupied=mutableListOf(controls)
        for(i in stops.keys) {
            val p=view.pt(loop[i])
            occupied.add(android.graphics.RectF(p.x-gap/2,p.y-gap/2,p.x+gap/2,p.y+gap/2))
        }
        for(i in labelStops(stop,view.camera.zoom)){
            val p=view.pt(loop[i])
            if(p.x !in 0f..size.width || p.y !in 0f..size.height) continue
            val label=stops.getValue(i)
            val w=paint.measureText(label)
            val h=18.dp.toPx()
            val right=Offset(p.x+gap,p.y-h/2)
            val left=Offset(p.x-gap-w,p.y-h/2)
            val choices=mutableListOf(if(p.x<center.x) right else left,if(p.x<center.x) left else right,
                Offset(p.x-w/2,p.y-gap-h),Offset(p.x-w/2,p.y+gap))
            if(controls.contains(p.x,p.y)) choices.add(Offset(p.x-w/2,controls.top-h))
            val candidates=choices.map {
                val x=it.x.coerceIn(0f,maxOf(0f,size.width-w))
                val y=it.y.coerceIn(top.toPx(),maxOf(top.toPx(),size.height-h))
                android.graphics.RectF(x,y,x+w,y+h)
            }
            val free=candidates.firstOrNull { box -> occupied.none { android.graphics.RectF.intersects(box,it) } }
            if(free==null && i!=stop && view.camera.zoom<4) continue
            val rect=free ?: candidates.firstOrNull { !android.graphics.RectF.intersects(controls,it) } ?: candidates.first()
            occupied.add(rect)
            val x=rect.left
            val y=rect.centerY()+4.dp.toPx()
            paint.style=android.graphics.Paint.Style.STROKE
            paint.strokeWidth=3.dp.toPx()
            paint.color=android.graphics.Color.WHITE
            drawContext.canvas.nativeCanvas.drawText(label,x,y,paint)
            paint.style=android.graphics.Paint.Style.FILL
            paint.color=if(i==stop) 0xff102821.toInt() else 0xff435879.toInt()
            drawContext.canvas.nativeCanvas.drawText(label,x,y,paint)
        }
        drawCircle(color,9.dp.toPx(),view.pt(loop[stop]))
        drawCircle(Color.White,4.dp.toPx(),view.pt(loop[stop]))
        userPoint?.let {
            val p=view.pt(it)
            drawCircle(Color(0x44FFBD00),13.dp.toPx(),p)
            drawCircle(Color.White,9.dp.toPx(),p)
            drawCircle(Color(0xFFFFC400),7.dp.toPx(),p)
        }
    }
}
