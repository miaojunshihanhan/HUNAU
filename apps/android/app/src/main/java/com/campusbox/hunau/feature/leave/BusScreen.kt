package com.campusbox.hunau.feature.leave

import android.Manifest.permission.*
import android.annotation.SuppressLint
import kotlinx.coroutines.channels.Channel
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.rotate
import android.location.LocationManager
import android.location.LocationListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
internal suspend fun fetchBus(url:String,post:Boolean=false):ByteArray = suspendCancellableCoroutine { continuation ->
    val request=Request.Builder().url(url).apply {
        if(post) post(ByteArray(0).toRequestBody())
    }.build()
    val call=busClient.newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object:okhttp3.Callback {
        override fun onFailure(call:okhttp3.Call,e:java.io.IOException){
            continuation.resumeWith(Result.failure(e))
        }
        override fun onResponse(call:okhttp3.Call,response:okhttp3.Response) {
            continuation.resumeWith(runCatching {
                response.use { check(it.isSuccessful); requireNotNull(it.body).bytes() }
            })
        }
    })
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
    var userPoint by remember { mutableStateOf<BusPoint?>(null) }
    var permitted by remember { mutableStateOf(context.checkSelfPermission(ACCESS_COARSE_LOCATION)==0) }
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        permitted=it.values.any { value -> value }
    }
    LaunchedEffect(Unit){ if(!permitted) ask.launch(arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)) }
    LaunchedEffect(permitted,lifecycle){
        if(permitted) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            val manager=context.getSystemService(LocationManager::class.java) ?: return@repeatOnLifecycle
            val listener=object:LocationListener {
                override fun onLocationChanged(fix:android.location.Location) {
                    if(!isActive) return
                    val p=devicePoint(fix.latitude,fix.longitude)
                    userPoint=p.takeIf { it.distance(loop[9])<3000 }
                    near=userPoint?.let(::nearest) ?: -1
                    if(!manual && near>=0) stop=near
                }
                override fun onProviderDisabled(provider:String) { userPoint=null;near=-1 }
            }
            try {
                val provider=listOf("fused","network","gps").firstOrNull { manager.isProviderEnabled(it) }
                    ?: return@repeatOnLifecycle
                manager.requestLocationUpdates(provider,5000L,4f,context.mainExecutor,listener)
                awaitCancellation()
            } catch(_:SecurityException){ permitted=false } finally {
                manager.removeUpdates(listener)
                userPoint=null
                near=-1
            }
        }
    }
    val refresh=remember { Channel<Unit>(Channel.CONFLATED) }
    var selection by remember { mutableStateOf(emptyList<Int>()) }
    var camera by remember { mutableStateOf(BusCamera()) }
    var refreshing by remember { mutableStateOf(false) }
    val requestRefresh: () -> Unit = {
        if(!refreshing){
            refreshing=true
            refresh.trySend(Unit)
        }
    }
    // 独立于网络轮询清理旧车，避免请求超时或等待重试延长显示时间。
    val expiry=fleet?.minOfOrNull { it.expiresAt }
    LaunchedEffect(expiry,lifecycle) {
        if(expiry!=null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay((expiry-System.currentTimeMillis()).coerceAtLeast(0L))
            val now=System.currentTimeMillis()
            fleet=fleet?.filterNot { it.expired(now) }
        }
    }
    LaunchedEffect(lifecycle,refresh){
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            try {
                while(isActive){
                    // 仅手动刷新展示反馈，快速响应时保留一段可见时间。
                    refresh.tryReceive()
                    val started=android.os.SystemClock.elapsedRealtime()
                    try {
                        val previous=fleet.orEmpty()
                        fleet=withContext(Dispatchers.IO){
                            val bytes=fetchBus("https://bus.jingzhixx.com/index.php/api/device/busGps",true)
                            decodeBuses(bytes.decodeToString(),previous,System.currentTimeMillis())
                        }
                        failed=false
                    } catch(e:CancellationException){throw e} catch(_:Exception){
                        failed=true
                        val now=System.currentTimeMillis()
                        fleet=fleet?.filterNot { it.expired(now) }?.map { it.hold(now) }
                    }
                    // 手动刷新与正在进行的轮询共用一次请求。
                    if(refreshing) {
                        refresh.tryReceive()
                        delay((550L-(android.os.SystemClock.elapsedRealtime()-started)).coerceAtLeast(0))
                        refreshing=false
                    }
                    withTimeoutOrNull(if(failed) 15000L else 3000L) { refresh.receive() }
                }
            } finally {
                val now=System.currentTimeMillis()
                fleet=fleet?.filterNot { it.expired(now) }?.map { it.suspendTracking(now) }
            }
        }
    }
    // 临时判向错误只影响预测和站点图，地图、点击和动画时钟共享全部有效车辆。
    val mapBuses=fleet.orEmpty().filterNot { it.expired(System.currentTimeMillis()) }
    val visible=mapBuses.filter { it.direction==direction || it.direction==0 }
    val next=visible.filter { !it.waiting && it.direction==direction }.minByOrNull { it.remaining(stop) }
    val green=Color(0xff198975)
    // 环线仅在展示时追加终点，站数与到站计算仍按唯一站点处理。
    val order=remember(direction) {
        val keys=stops.keys.toList()
        keys.indices.map { keys[(keys.indexOf(2)+direction*it).mod(keys.size)] }
    }
    val clock=rememberBusClock(lifecycle,mapBuses)
    var terminal by remember { mutableStateOf(false) }
    val selectedIndex=if(terminal) order.size else order.indexOf(stop)
    val scroll=rememberScrollState()
    val density=androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(direction,stop,terminal,scroll.viewportSize){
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
                BusMap(stop,mapBuses,direction,top,clock,camera,{camera=it},selection.singleOrNull(),
                    { terminal=false;stop=it;manual=true },{selection=it},userPoint)
                Row(Modifier.align(Alignment.BottomEnd).padding(12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    CompositionLocalProvider(LocalContentColor provides Color.Black){
                        Box(Modifier.background(Color.White,CircleShape)){
                            CampusIconAction("复位地图",{camera=BusCamera()}) {
                                Canvas(Modifier.size(22.dp)) {
                                    val stroke=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())
                                    drawCircle(Color.Black,8.dp.toPx(),style=stroke)
                                    drawCircle(Color.Black,3.dp.toPx())
                                    for(i in 0..3) {
                                        rotate(i*90f) { drawLine(Color.Black,Offset(center.x,0f),Offset(center.x,4.dp.toPx()),2.dp.toPx()) }
                                    }
                                }
                            }
                        }
                        Box(Modifier.background(Color.White,CircleShape)){
                            CampusRefreshAction("刷新校车位置",requestRefresh,!refreshing)
                        }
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
                        fleet==null && !failed -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        next!=null -> {
                            Text("预计 "+next.eta(stop)+" 分钟到站",color=green,fontWeight=FontWeight.Bold,fontSize=17.sp)
                            Text("最近车辆 · "+next.id+" 号车")
                        }
                        visible.isNotEmpty() && visible.all { it.waiting } -> Text("等待校车定位更新")
                        visible.isNotEmpty() -> Text("正在判断行驶方向")
                        !failed -> RecordEmpty(R.drawable.ic_service_bus,"暂无校车")
                    }
                }
            }
            Box(Modifier.horizontalScroll(scroll).navigationBarsPadding().padding(bottom=bottom+16.dp)){
                BusStations(order,direction,visible,clock,selectedIndex,near) { i,last ->
                    terminal=last
                    stop=i
                    manual=true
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
    if(selection.isNotEmpty()) {
        BusDetails(selection,fleet.orEmpty(),stop,
            { selection=listOf(it) },{selection=emptyList()})
    }
}

@Composable
internal fun BusStations(order:List<Int>,direction:Int,visible:List<Shuttle>,clock:LongState,
                         selectedIndex:Int,near:Int,select:(Int,Boolean)->Unit) {
    val rail=remember(order,direction) { BusRail(order,direction) }
    val stations=order+order.first()
    val paint=remember { ShuttlePaint() }
    val green=Color(0xff198975)
    Column {
        // 和地图共用同一个帧时钟。换向已经反转站序，车辆始终向右驶向下一站。
        val buses=visible.filter { it.direction==direction }
        Canvas(Modifier.size((stations.size*64).dp,30.dp).semantics {
            contentDescription=buses.joinToString("，") { if(it.waiting) "${it.id} 号校车等待定位" else "${it.id} 号校车驶向${stops[it.nextStop]}" }
        }) {
            val time=clock.longValue
            buses.forEach { bus ->
                val index=rail.indexAt(bus.motion.at(time))
                val p=Offset((32+64*index).dp.toPx(),center.y)
                paint.draw(this,p,bus,0.0,1.0,false)
            }
        }
        Row {
            stations.forEachIndexed { index,i ->
                val active=index==selectedIndex
                Column(Modifier.width(64.dp).clickable { select(i,index==stations.lastIndex) },horizontalAlignment=Alignment.CenterHorizontally){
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
}

// 白色折角的上下边与绿色线芯齐平，尖端共用同一顶点。
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBusArrow(){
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
private fun BusDetails(ids:List<Int>,fleet:List<Shuttle>,stop:Int,pick:(Int)->Unit,close:()->Unit){
    val id=ids.singleOrNull()
    val bus=fleet.find { it.id==id }
    CampusGlassAlertDialog(close,title={ Text(if(id==null) "选择校车" else "$id 号校车") },
        confirmButton={ TextButton(close){ Text("关闭") } },
        text={
            when {
                id==null -> ids.forEach { number ->
                    val item=fleet.find { it.id==number }
                    TextButton({pick(number)},Modifier.fillMaxWidth(),enabled=item!=null){
                        Text("$number 号校车 · "+(item?.directionText ?: "位置已失效"))
                    }
                }
                bus==null -> Text("车辆位置已失效")
                else -> Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                    ShuttlePreview(bus)
                    BusField("行驶状态",if(bus.waiting) "等待定位" else if(bus.parked) "停车中" else "行驶中")
                    BusField("行驶方向",bus.directionText)
                    BusField(if(bus.waiting) "最后位置" else "当前位置",bus.nearby+"附近")
                    bus.nextStop?.let {
                        BusField("下一站",stops.getValue(it))
                        BusField("距所选站点","${bus.remaining(stop).toInt()} 米")
                        BusField("预计到站","${bus.eta(stop)} 分钟")
                    }
                }
            }
        })
}

@Composable
internal fun ShuttlePreview(bus:Shuttle){
    val paint=remember { ShuttlePaint() }
    var orbit by remember(bus.id) { mutableStateOf(ShuttleOrbit()) }
    Canvas(Modifier.fillMaxWidth().height(160.dp)
        .semantics { contentDescription="${bus.id} 号校车模型，左右旋转，上下调整视角，双击复位" }
        .pointerInput(bus.id) {
            detectDragGestures { change,delta ->
                change.consume()
                orbit=orbit.drag(delta.x/size.width,delta.y/size.height)
            }
        }.pointerInput(bus.id) {
            detectTapGestures(onDoubleTap={ orbit=ShuttleOrbit() })
        }) {
        paint.draw(this,center,bus,0.0,4.0,false,orbit)
    }
}

@Composable
private fun BusField(label:String,value:String){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Text(label,Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value,fontWeight=FontWeight.SemiBold)
    }
}
