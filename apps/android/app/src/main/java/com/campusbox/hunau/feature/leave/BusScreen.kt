package com.campusbox.hunau.feature.leave

import android.Manifest.permission.*
import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.painterResource
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import com.campusbox.hunau.R
import com.campusbox.hunau.app.appHttpClientBuilder
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

private val busClient=appHttpClientBuilder().callTimeout(8,TimeUnit.SECONDS).build()
private fun fetchBus(url:String,post:Boolean=false):ByteArray {
    val request=Request.Builder().url(url).apply {
        if(post) post(ByteArray(0).toRequestBody())
    }.build()
    return busClient.newCall(request).execute().use {
        check(it.isSuccessful)
        requireNotNull(it.body).bytes()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("MissingPermission")
@Composable
internal fun BusScreen(lifecycle:Lifecycle,secondary:Boolean,bottom:Dp,back:()->Unit){
    val context=LocalContext.current
    var stop by remember { mutableIntStateOf(9) }
    var manual by remember { mutableStateOf(false) }
    var near by remember { mutableIntStateOf(-1) }
    var direction by remember { mutableIntStateOf(1) }
    var fleet by remember { mutableStateOf<List<Shuttle>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var updated by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var permitted by remember { mutableStateOf(context.checkSelfPermission(ACCESS_COARSE_LOCATION)==0) }
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        permitted=it.values.any { value -> value }
    }
    LaunchedEffect(Unit){ if(!permitted) ask.launch(arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)) }
    LaunchedEffect(permitted,lifecycle){
        if(permitted) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            val signal=CancellationSignal()
            try {
                val manager=context.getSystemService(LocationManager::class.java)!!
                val provider=listOf("fused","network","gps").firstOrNull { manager.isProviderEnabled(it) } ?: return@repeatOnLifecycle
                manager.getCurrentLocation(provider,signal,context.mainExecutor){ fix ->
                    if(fix!=null && !signal.isCanceled){
                        val p=devicePoint(fix.latitude,fix.longitude)
                        if(p.distance(loop[9])<3000){
                            near=nearest(p)
                            if(!manual) stop=near
                        }
                    }
                }
                delay(10000)
            } catch(_:SecurityException){ permitted=false } finally { signal.cancel() }
        }
    }
    var refresh by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val requestRefresh: () -> Unit = {
        if(!refreshing){
            refreshing=true
            refresh++
        }
    }
    LaunchedEffect(lifecycle,refresh){
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            launch { while(isActive){ now=System.currentTimeMillis();delay(1000) } }
            while(isActive){
                // 仅手动刷新展示反馈，快速响应时保留一段可见时间。
                val feedback=if(refreshing) launch { delay(550) } else null
                try {
                    val previous=fleet.orEmpty()
                    fleet=withContext(Dispatchers.IO){
                        val bytes=fetchBus("https://bus.jingzhixx.com/index.php/api/device/busGps",true)
                        decodeBuses(bytes.decodeToString(),previous,System.currentTimeMillis())
                    }
                    updated=System.currentTimeMillis()
                    failed=false
                } catch(e:CancellationException){throw e} catch(_:Exception){failed=true}
                feedback?.join()
                refreshing=false
                delay(if(failed) 15000L else 10000L)
            }
        }
    }
    val stale=updated>0 && now-updated>90000
    val visible=if(stale) emptyList() else fleet.orEmpty().filter { it.direction==direction || it.direction==0 }
    val next=visible.filter { it.direction==direction }.minByOrNull { it.remaining(stop) }
    val green=Color(0xff198975)
    // 环线仅在展示时追加终点，站数与到站计算仍按唯一站点处理。
    val order=remember(direction) {
        val keys=stops.keys.toList()
        keys.indices.map { keys[(keys.indexOf(2)+direction*it).mod(keys.size)] }
    }
    val stations=order+order.first()
    var terminal by remember { mutableStateOf(false) }
    val scroll=rememberScrollState()
    val density=androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(direction,stop,terminal,scroll.viewportSize){
        val selectedIndex=if(terminal) stations.lastIndex else order.indexOf(stop)
        val x=with(density){ (32+selectedIndex*64).dp.roundToPx() }
        scroll.scrollTo((x-scroll.viewportSize/2).coerceAtLeast(0))
    }
    val km=remember { loop.indices.sumOf { loop[it].distance(loop[(it+1)%loop.size]) } / 1000 }
    val top=WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val pullState=androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(refreshing,requestRefresh,Modifier.fillMaxSize(),
        state=pullState,indicator={
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                state=pullState,isRefreshing=refreshing,modifier=Modifier.align(Alignment.TopCenter).padding(top=top)
            )
        }){
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState())){
            Box(Modifier.fillMaxWidth()){
                // 仅向上扩展底图，路线仍位于安全区内。
                Spacer(Modifier.fillMaxWidth().padding(top=top).aspectRatio(1.14f))
                BusMap(stop,visible,direction,top)
                Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).background(Color.White,CircleShape)){
                    CompositionLocalProvider(LocalContentColor provides Color.Black){
                        CampusRefreshAction("刷新校车位置",requestRefresh,!refreshing)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(top=16.dp,bottom=16.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("湖南农业大学校内专线",Modifier.weight(1f),fontSize=21.sp,fontWeight=FontWeight.Black)
                    Text(if(direction==1) "顺时针" else "逆时针",Modifier.padding(start=10.dp).background(green.copy(.08f),RoundedCornerShape(5.dp)).padding(6.dp,2.dp),color=green)
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("丰泽公寓 → 丰泽公寓",Modifier.weight(1f),fontSize=16.sp)
                    TextButton({direction = -direction},shape=RoundedCornerShape(8.dp),colors=ButtonDefaults.textButtonColors(containerColor=Color.Gray.copy(.08f))){Text("⇄  换向")}
                }
                Text("票价 1 元    全线 "+order.size+" 站    全程约 %.1f 公里".format(km),color=MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(18.dp))
                Text(stops.getValue(stop),Modifier.padding(bottom=10.dp),fontSize=19.sp,fontWeight=FontWeight.Bold)
                Column(Modifier.fillMaxWidth().background(Color.Gray.copy(.055f),RoundedCornerShape(10.dp))
                    .border(1.dp,Color.Gray.copy(.12f),RoundedCornerShape(10.dp)).padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    if(failed) Text("校车刷新失败，15 秒后重试")
                    when {
                        stale -> Text("数据已过期")
                        fleet==null && !failed -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        next!=null -> {
                            Text("预计 "+next.eta(stop)+" 分钟到站",color=green,fontWeight=FontWeight.Bold,fontSize=17.sp)
                            Text("最近车辆 · "+next.id+" 号车")
                        }
                        visible.isNotEmpty() -> Text("正在判断行驶方向")
                        !failed -> RecordEmpty(R.drawable.ic_service_bus,"暂无校车")
                    }
                }
            }
            Row(Modifier.horizontalScroll(scroll).navigationBarsPadding().padding(bottom=bottom+16.dp)){
                stations.forEachIndexed { index,i ->
                    val active=stop==i && terminal==(index==stations.lastIndex)
                    Column(Modifier.width(64.dp).clickable { terminal=index==stations.lastIndex;stop=i;manual=true },horizontalAlignment=Alignment.CenterHorizontally){
                        Box(Modifier.height(24.dp)){
                            if(index!=0 && visible.any { it.direction==direction && order.minBy { j -> it.remaining(j) }==i })
                                Icon(painterResource(R.drawable.ic_service_bus),"车辆驶向",Modifier.size(22.dp),tint=green)
                        }
                        Box(Modifier.fillMaxWidth().height(26.dp),contentAlignment=Alignment.Center){
                            Box(Modifier.fillMaxWidth().padding(start=if(index==0) 32.dp else 0.dp,end=if(index==stations.lastIndex) 32.dp else 0.dp).height(6.dp).background(green))
                            if(index==0 || index==stations.lastIndex){
                                Canvas(Modifier.size(if(active) 26.dp else 20.dp)){
                                    drawCircle(green)
                                    val r=size.width/2
                                    val head=center-Offset(0f,r*.16f)
                                    drawCircle(Color.White,r*.48f,head)
                                    drawPath(Path().apply {
                                        moveTo(center.x-r*.41f,center.y+r*.08f)
                                        lineTo(center.x,center.y+r*.68f)
                                        lineTo(center.x+r*.41f,center.y+r*.08f)
                                        close()
                                    },Color.White)
                                    drawCircle(green,r*.18f,head)
                                }
                            } else {
                                Canvas(Modifier.size(24.dp)){ drawBusArrow() }
                            }
                        }
                        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.TopCenter){
                            Text(stops.getValue(i).toList().joinToString("\n"),fontSize=if(active) 19.sp else 16.sp,fontWeight=if(active) FontWeight.Bold else FontWeight.Normal,color=if(active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            if(i==near) Text("离\n我\n最\n近",Modifier.align(Alignment.TopEnd).padding(end=3.dp),color=green,fontSize=12.sp,lineHeight=16.sp)
                        }
                    }
                }
            }
        }
        if(secondary) {
            Surface(
                modifier=Modifier.align(Alignment.TopStart).padding(top=top).padding(12.dp),
                shape=CircleShape,
                color=MaterialTheme.colorScheme.surface,
                shadowElevation=3.dp
            ) { CampusBackButton(back) }
        }
    }
}

// 白色折角的上下边与绿色线芯齐平，尖端共用同一顶点。
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBusArrow(){
    val x=center.x
    val y=center.y
    val h=3.dp.toPx()
    drawPath(Path().apply {
        moveTo(x-5.dp.toPx(),y-h)
        lineTo(x-1.dp.toPx(),y-h)
        lineTo(x+5.dp.toPx(),y)
        lineTo(x-1.dp.toPx(),y+h)
        lineTo(x-5.dp.toPx(),y+h)
        lineTo(x+1.dp.toPx(),y)
        close()
    },Color.White)
}

@Composable
private fun BoxScope.BusMap(stop:Int,vehicles:List<Shuttle>,direction:Int,top:Dp){
    val tiles=remember { mutableStateMapOf<Int,ImageBitmap>() }
    LaunchedEffect(Unit){
        repeat(6){ i -> launch {
            val tile=withContext(Dispatchers.IO){
                runCatching {
                    val data=fetchBus("https://wprd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=7&x="+(53353+i%2)+"&y="+(27416+i/2)+"&z=16")
                    BitmapFactory.decodeByteArray(data,0,data.size).asImageBitmap()
                }.getOrNull()
            }
            if(tile!=null) tiles[i]=tile
        }}
    }
    val color=Color(0xff00835f)
    val bus=painterResource(R.drawable.ic_service_bus)
    Canvas(Modifier.matchParentSize().background(Color(0xffeff7fc)).clipToBounds()){
        val origin=center+Offset(0f,top.toPx()/2)
        val scale=size.width/1000f
        val side=539.2f*scale
        tiles.forEach { (i,tile) ->
            drawImage(tile,dstOffset=IntOffset((origin.x+(i%2-1.024505f)*side).toInt(),(origin.y+(i/2-1.443387f)*side).toInt()),
                dstSize=IntSize(side.toInt()+1,side.toInt()+1),alpha=.72f)
        }
        fun pt(p:BusPoint)=origin+Offset(p.x.toFloat()*scale,-p.y.toFloat()*scale)
        val path=Path().apply {
            loop.forEachIndexed { i,p -> val q=pt(p);if(i==0) moveTo(q.x,q.y) else lineTo(q.x,q.y) }
            close()
        }
        drawPath(path,color,style=androidx.compose.ui.graphics.drawscope.Stroke(9.dp.toPx(),join=StrokeJoin.Round))
        drawPath(path,Color(0xff00c28a),style=androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx(),join=StrokeJoin.Round))
        loop.indices.forEach { i ->
            val a=pt(loop[i])
            val b=pt(loop[(i+1)%loop.size])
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
            val p=pt(loop[i])
            drawCircle(Color.Black,5.dp.toPx(),p)
            drawCircle(Color.White,3.5.dp.toPx(),p)
            if(i==stop || i in listOf(0,9,17,21) && pt(loop[stop]).minus(p).getDistance()>70.dp.toPx()){
                val label=stops.getValue(i)
                val x=if(p.x<center.x) p.x+12.dp.toPx() else p.x-12.dp.toPx()-paint.measureText(label)
                val y=p.y+4.dp.toPx()
                paint.style=android.graphics.Paint.Style.STROKE
                paint.strokeWidth=3.dp.toPx()
                paint.color=android.graphics.Color.WHITE
                drawContext.canvas.nativeCanvas.drawText(label,x,y,paint)
                paint.style=android.graphics.Paint.Style.FILL
                paint.color=if(i==stop) 0xff102821.toInt() else 0xff435879.toInt()
                drawContext.canvas.nativeCanvas.drawText(label,x,y,paint)
            }
        }
        drawCircle(color,9.dp.toPx(),pt(loop[stop]))
        drawCircle(Color.White,4.dp.toPx(),pt(loop[stop]))
        vehicles.forEach {
            val p=pt(it.point)
            drawCircle(Color.White,13.dp.toPx(),p)
            val r=11.dp.toPx()
            translate(p.x-r,p.y-r){ with(bus){draw(androidx.compose.ui.geometry.Size(2*r,2*r),colorFilter=ColorFilter.tint(color))} }
        }
    }
    Text(if(tiles.isEmpty()) "线路示意" else "© 高德地图",Modifier.align(Alignment.BottomStart).padding(6.dp),color=Color.DarkGray,fontSize=10.sp)
}
