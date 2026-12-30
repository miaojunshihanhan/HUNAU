package com.campusbox.hunau.feature.library

import android.graphics.Paint
import androidx.compose.ui.res.painterResource
import com.campusbox.hunau.R
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlin.math.*

internal fun Cell.status()=when { disabled->"不可用";label!=""->label;else->"可预约" }

// GPU 不可用时共享顶点、镜头和命中测试，按三角形深度排序绘制。
private data class Face(val depth:Float,val path:Path,val color:Color)
private fun software(f:Frame):List<Face> {
    val faces=ArrayList<Face>()
    f.instances(true).forEachIndexed { k,list ->
        val m=f.bank.parts[k]
        for(b in list.indices step 4) {
            val cs=cos(list[b+3]);val sn=sin(list[b+3])
            for(i in m.indices step 30) {
                var depth=0f
                val path=Path()
                for(j in i..i+20 step 10){
                    val localX=m[j]*if(list[b+1]>0f)list[b+1] else 1f
                    val x=localX*cs+m[j+2]*sn+list[b]
                    val y=m[j+1]+min(list[b+1],0f)
                    val z=m[j+2]*cs-localX*sn+list[b+2]
                    val p=f.point(x,y,z)
                    if(i==j)path.moveTo(p.x,p.y) else path.lineTo(p.x,p.y)
                    depth+=(z*f.camera.c-x*f.camera.s)*f.camera.u+y*f.camera.v
                }
                path.close()
                val light=.83f-.14f*m[i+3]+.16f*m[i+4]+.08f*m[i+5]
                faces.add(Face(depth,path,Color(m[i+6]*light,m[i+7]*light,m[i+8]*light)))
            }
        }
    }
    return faces.sortedBy { it.depth }
}

@Composable internal fun LibraryScene(layout:Layout?,keyName:String,floor:Int,flat:Boolean,live:Boolean,threeD:Boolean,
    selected:String,focus:String,full:Boolean,toggle:()->Unit,pick:(String)->Unit,modifier:Modifier) {
    val ctx=LocalContext.current
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember(retry) { mutableStateOf(false) }
    var bank by remember(retry) { mutableStateOf<MeshBank?>(null) }
    LaunchedEffect(retry){
        bank=withContext(Dispatchers.IO){runCatching { MeshBank(ctx.assets.open("library.bin").use { it.readBytes() }) }.getOrNull()}
        failed=bank==null
    }
    var fallback by remember(retry){mutableStateOf(false)}
    var ready by remember(retry){mutableStateOf(false)}
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    var cam by remember { mutableStateOf(Camera()) }
    val reduced=!android.animation.ValueAnimator.areAnimatorsEnabled()
    var paused by remember { mutableStateOf(reduced) }
    val map=layout?.takeIf { it.valid }
    var shown by remember { mutableStateOf<Layout?>(null) }
    var alpha by remember { mutableFloatStateOf(1f) }
    var reset by remember { mutableIntStateOf(0) }
    var motion by remember { mutableStateOf<Job?>(null) }
    val scope=rememberCoroutineScope()
    val owner=LocalLifecycleOwner.current
    val density=LocalDensity.current.density
    val latestFocus by rememberUpdatedState(focus)
    val currentMap by rememberUpdatedState(map)
    val frame=bank?.takeIf { bounds.width>0 && bounds.height>0 }?.let {
        Frame(it,shown,cam,bounds.width,bounds.height,"走廊" in keyName,flat,floor)
    }
    val latest by rememberUpdatedState(frame)
    suspend fun move(to:Camera,ms:Int,fade:Float=1f) {
        val from=cam;val start=alpha
        if(reduced){ cam=to;alpha=fade;return }
        animate(0f,1f,animationSpec=tween(ms)){ t,_ ->
            cam=Camera(from.yaw+(to.yaw-from.yaw)*t,from.pitch+(to.pitch-from.pitch)*t,
                from.zoom+(to.zoom-from.zoom)*t,from.pan+(to.pan-from.pan)*t,
                from.pivot+(to.pivot-from.pivot)*t,from.pivotHeight+(to.pivotHeight-from.pivotHeight)*t)
            alpha=start+(fade-start)*t
        }
    }
    fun center(c:Cell){
        // 切换房间和定位可能发生在同一帧，上一帧的网格尺寸会把边缘座位投到屏幕外。
        val f=latest?.copy(camera=cam,map=shown ?: return) ?: return
        val target=f.focused(c,max(cam.zoom,70*density*cam.zoom/f.scale))
        motion?.cancel()
        motion=scope.launch { move(target,350) }
    }
    LaunchedEffect(keyName,map!=null,flat,reset,floor){
        motion?.cancel()
        val end=if(map!=null)Camera(if(flat)0f else -.22f,if(flat)1.570796f else .94f) else Camera(if(floor>0)0f else -.31f)
        if((shown==null)!=(map==null)){
            move(cam.copy(zoom=if(map!=null)2.5f else .7f,pan=Offset.Zero,pivot=Offset.Zero,pivotHeight=0f),450,.38f)
            shown=currentMap
            cam=end.copy(zoom=if(map!=null).65f else 2.5f)
            move(end,450)
        }else { shown=map;move(end,450) }
        shown=currentMap
        if(latestFocus!="") shown?.seats?.find { it.num==latestFocus }?.let(::center)
    }
    LaunchedEffect(map,focus,bounds){
        if(shown!=null && map!=null)shown=map
        if(focus!="" && shown!=null && alpha==1f)map?.seats?.find { it.num==focus }?.let(::center)
    }
    LaunchedEffect(paused,owner,map==null,floor,fallback,reset) {
        if(paused || map!=null || floor>0 || reduced)return@LaunchedEffect
        delay(950)
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last=withFrameNanos { it }
            while(isActive){
                delay(if(fallback) 120 else 33)
                val now=withFrameNanos { it }
                cam=cam.copy(yaw=(cam.yaw+(now-last)/60e9f*6.283185f)%6.283185f)
                last=now
            }
        }
    }
    LaunchedEffect(bank,ready,retry){if(bank!=null && !ready){delay(3000);fallback=true}}
    val tap by rememberUpdatedState<(Offset,Boolean)->Unit> { point,double ->
        val f=latest
        val c=f?.hit(point)
        if(c!=null && alpha==1f){
            if(double || f.scale<52*density)center(c)
            else if(live && c.status()=="可预约"){pick(c.num);center(c)}
        } else if(double){paused=true;cam=cam.copy(zoom=(cam.zoom*1.6f).coerceAtMost(8f))}
    }
    Box(modifier.clipToBounds().onSizeChanged {bounds=it}){
        if(frame!=null)Box(Modifier.matchParentSize().graphicsLayer { this.alpha=alpha }) {
            if(!fallback)key(retry){
                AndroidView(factory={ LibraryTexture(it){ ok->if(ok)ready=true else fallback=true } },
                    modifier=Modifier.matchParentSize(),onRelease={it.dispose()},update={it.show(frame)})
            }else {
                var faces by remember {mutableStateOf<List<Face>>(emptyList())}
                LaunchedEffect(bank){
                    snapshotFlow { latest }.collect { next ->
                        if(next!=null){
                            faces=withContext(Dispatchers.Default){software(next)}
                            ready=true
                        }
                    }
                }
                Canvas(Modifier.matchParentSize()){faces.forEach {drawPath(it.path,it.color)}}
            }
            val paint=remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign=Paint.Align.CENTER;isFakeBoldText=true } }
            var fingers by remember { mutableIntStateOf(0) }
            Canvas(Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while(true) fingers=awaitPointerEvent(PointerEventPass.Initial).changes.count { it.pressed }
                }
            }.pointerInput(flat,map!=null) {
                detectTransformGestures { _,drag,scale,_ ->
                    if(alpha<1f)return@detectTransformGestures
                    paused=true;motion?.cancel()
                    val f=latest?.copy(camera=cam) ?: return@detectTransformGestures
                    val pan=flat || fingers>1 || scale!=1f
                    if(pan){
                        val maxZoom=max(5f,cam.zoom*150*density/f.scale)
                        val zoom=if(scale==1f)cam.zoom else (cam.zoom*scale).coerceIn(.5f,maxZoom)
                        cam=f.dragged(drag,zoom)
                    }else{
                        cam=cam.copy(yaw=cam.yaw+drag.x*3.14f/size.width,
                            pitch=(cam.pitch+drag.y*1.6f/size.height).coerceIn(if(f.map==null).08f else .48f,1.54f))
                    }
                }
            }.pointerInput(Unit){detectTapGestures(onTap={tap(it,false)},onDoubleTap={tap(it,true)})}){
                if(live)frame.map?.seats?.forEach { c ->
                    val p=frame.seat(c)
                    val active=selected==c.num
                    val color=when {active->CampusActionGreen;c.disabled->Color.LightGray;c.label!=""->Color.Gray;else->Color(0xffacf0bd)}
                    drawCircle(color,min(17.dp.toPx(),frame.scale*(if(active).32f else .23f)),p)
                    if(frame.scale>=35.dp.toPx()){
                        paint.textSize=min(14.sp.toPx(),frame.scale*.17f)
                        paint.color=if(active)android.graphics.Color.WHITE else android.graphics.Color.BLACK
                        drawContext.canvas.nativeCanvas.drawText(if(c.disabled)"–" else if(c.label!="")"×" else c.num,p.x,p.y+paint.textSize*.34f,paint)
                    }
                }
            }
        }
        if(failed)CampusGlassButton("重新加载模型",{retry++},Modifier.align(Alignment.Center))
        else if(!ready)CircularProgressIndicator(Modifier.align(Alignment.Center))
        if(full && live && threeD && map!=null && ready && !failed){
            Column(Modifier.align(Alignment.TopEnd).padding(12.dp).campusGlass(16.dp)
                .padding(horizontal=12.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                @Composable fun entry(label:String,symbol:String,color:Color){
                    Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(18.dp).background(color,androidx.compose.foundation.shape.CircleShape),
                            contentAlignment=Alignment.Center){
                            Text(symbol,color=Color.Black,style=MaterialTheme.typography.labelMedium)
                        }
                        Text(label,style=MaterialTheme.typography.labelMedium)
                    }
                }
                entry("空闲 "+map.seats.count { it.status()=="可预约" },"",Color(0xffacf0bd))
                entry("已占用","×",Color.Gray)
                entry("不可用","–",Color.LightGray)
            }
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(4.dp).campusGlass(24.dp)){
            if(map==null && !reduced && floor==0)CampusIconAction(if(paused)"继续旋转" else "暂停旋转",{paused=!paused}){
                Icon(painterResource(if(paused)R.drawable.ic_library_play else R.drawable.ic_library_pause),null,Modifier.size(20.dp))
            }
            CampusIconAction("复位",{reset++;paused=true}){ Icon(painterResource(R.drawable.ic_library_reset),null,Modifier.size(20.dp)) }
            CampusIconAction(if(full)"收起" else "全屏",toggle){
                Icon(painterResource(if(full)R.drawable.ic_library_collapse else R.drawable.ic_library_expand),null,Modifier.size(21.dp))
            }
        }
    }
}
