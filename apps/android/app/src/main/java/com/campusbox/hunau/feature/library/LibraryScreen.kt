package com.campusbox.hunau.feature.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.campusbox.hunau.R
import com.campusbox.hunau.app.*
import com.campusbox.hunau.navigation.ChildBack
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.*

private val levels=listOf("firstLevelName","secondLevelName","thirdLevelName")
private val defaults=levels.associateWith { "" }
private val kinds=mapOf("title" to "书名","author" to "作者","isbn" to "ISBN")
internal data class BookingSummary(val number:String,val place:String,val slot:Slot,val cancelling:Boolean=false)
internal data class Prompt(val title:String,val body:String,val booking:BookingSummary?=null,val confirm:(()->Unit)?=null)
internal class LibraryModel(session:CampusSession):ViewModel() {
    private val api=LibraryApi(session)
    var tab by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var writing by mutableStateOf(false)
    var problem by mutableStateOf("")
    var notice by mutableStateOf("")
    var prompt by mutableStateOf<Prompt?>(null)
    var filter by mutableStateOf(defaults)
    var date by mutableStateOf(LocalDate.now(china))
    var times by mutableStateOf<List<String>>(emptyList())
    var slot by mutableStateOf(Slot(date.toString(),"",""))
    var rooms by mutableStateOf<List<JSONObject>>(emptyList())
    var current by mutableStateOf<List<JSONObject>>(emptyList())
    var history by mutableStateOf<List<JSONObject>?>(null)
    var cursor by mutableStateOf("")
    var grid by mutableStateOf<Layout?>(null)
    var room by mutableStateOf(JSONObject())
    var keyword by mutableStateOf("")
    var kind by mutableStateOf("title")
    var books by mutableStateOf<List<Volume>>(emptyList())
    var page by mutableIntStateOf(0)
    var count by mutableIntStateOf(0)
    private var job:Job?=null
    var config by mutableStateOf(JSONObject())
    var liveData by mutableStateOf(JSONObject())
    var stage by mutableIntStateOf(0)
    var full by mutableStateOf(false)
    var mode by mutableIntStateOf(0)
    var selected by mutableStateOf("")
    var focus by mutableStateOf("")
    var query by mutableStateOf("")
    var dates by mutableStateOf<List<String>>(emptyList())
    var building by mutableStateOf("")
    var floor by mutableStateOf("")
    val child get()=stage>0 || history!=null || full
    fun cancelRead(){
        if(writing)return
        job?.cancel();busy=false;problem=""
    }
    fun clearSelection(){
        selected="";focus="";query="";mode=0
        if(tab==0) { if(stage==2)requested?.let {slot=it};stage=0;grid=null }
    }
    fun clearRoom(){clearSelection();stage=0;grid=null;full=false;room=JSONObject()}
    fun close() {
        if(writing)return
        if(full){full=false;return}
        cancelRead()
        when {
            history!=null -> history=null
            tab==1 && stage==2 -> {clearSelection();stage=1}
            else -> { clearRoom();if(tab==1 && rooms.isEmpty()){date=LocalDate.now(china);refresh()} }
        }
    }
    fun changeTab(i:Int) {
        if(writing || i==tab)return
        cancelRead();clearRoom();history=null;tab=i;date=LocalDate.now(china);refresh()
    }
    var starts by mutableStateOf<List<String>>(emptyList())
        private set
    fun ends(start:String):List<String> {
        val dayKey=dayPrefix()
        val pauses=config.rows("commonPauseTimes")+config.optJSONObject("commonTimeConfig")?.rows(dayKey+"PauseTimes").orEmpty()+
            (if(tab==0)liveData.rows("commonPauseTimes") else emptyList())
        val breaks=pauses.map { clock(it.s("startTime")) to clock(it.s("endTime")) }
        return times.filter { end -> validRange(start,end,config.optDouble("minReserveDuration",0.0),
            config.optDouble("reserveDuration",0.0),breaks) }
    }
    private fun dayPrefix()=listOf("mon","tues","wed","thur","fri","sat","sun")[date.dayOfWeek.value-1]
    fun setTimes(){
        val hours=config.optJSONObject("commonTimeConfig")
        val key=dayPrefix()
        fun limit(k:String,fallback:String):String {
            val raw=if(tab==0) liveData.s(k.replaceFirstChar {it.lowercase()}) else hours?.s(key+k).orEmpty()
            return clock(raw).ifBlank {fallback}
        }
        val start=LocalTime.parse(limit("StartTime","00:00")).toSecondOfDay()/60
        val end=LocalTime.parse(limit("EndTime","00:00")).toSecondOfDay()/60
        if(end<=start || limit("StartTime","").isEmpty()){times=emptyList();starts=emptyList();slot=Slot(date.toString(),"","");return}
        val now=ZonedDateTime.now(china)
        times=(start..end step config.optInt("timeUnit",30).coerceIn(1,1440)).map {
            LocalTime.of(it/60,it%60)
        }.filter { date.atTime(it).atZone(china)>=now }.map { it.toString() }
        starts=times.filter { ends(it).isNotEmpty() }
        val first=starts.firstOrNull().orEmpty()
        val last=ends(first).take(4).lastOrNull().orEmpty()
        if(slot.day!=date.toString() || slot.start !in times || slot.end !in ends(slot.start))
            slot=Slot(date.toString(),first,last)
    }
    private fun <T> launch(write:Boolean=false,load:()->T,done:(T)->Unit) {
        if(writing) return
        job?.cancel()
        busy=true
        writing=write
        problem=""
        job=viewModelScope.launch {
            try {
                val value=withContext(Dispatchers.IO) { if(write) load() else readRequest { load() } }
                writing=false
                busy=false
                done(value)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                currentCoroutineContext().ensureActive()
                busy=false
                writing=false
                problem=when(e) {
                    is SessionExpired -> "登录已失效，请重新登录"
                    is IllegalStateException -> e.message ?: "操作失败"
                    else -> if(write) "结果待确认，请刷新核实" else "加载失败，请重试"
                }
                if(!write && tab==0 && stage==0 && problem in listOf("暂无匹配座位","匹配座位已失效，请重新匹配")) {
                    notice=problem;problem=""
                }
                if(write) {
                    clearRoom()
                    notice=problem
                }
            }
        }
    }
    fun changeDate(day:String){
        date=LocalDate.parse(day);times=emptyList();starts=emptyList();refresh()
    }
    fun refresh(){
        if(history!=null){records();return}
        if(tab==2){if(keyword.isNotBlank())search();return}
        if(stage==2 && tab==1){enter();return}
        val quick=tab==0
        if(quick)clearRoom()
        if(stage==0){rooms=emptyList();times=emptyList();starts=emptyList()}
        val day=date.toString()
        launch(load={
            val index=api.index()
            val live=if(quick)api.live() else JSONObject()
            Triple(index,live,api.rooms(live.s("ymd").ifBlank { live.s("day") }.ifBlank {day}))
        }) { (index,live,list) ->
            current=index.rows("curReserves")
            config=index.optJSONObject("seatConfig") ?: JSONObject()
            liveData=live
            if(quick)date=LocalDate.parse(live.s("ymd").ifBlank {live.s("day")}.ifBlank {day})
            rooms=list
            if(list.none { it.s(levels[0])==building })building=list.firstOrNull()?.s(levels[0]).orEmpty()
            val floors=list.filter { it.s(levels[0])==building }.map { it.s(levels[1]) }
            if(floor !in floors)floor=floors.preferredFloor()
            if(quick && list.isNotEmpty()){
                val venue=filter[levels[0]].orEmpty().takeIf { v->list.any { it.s(levels[0])==v } }.orEmpty()
                val choices=list.filter { venue=="" || it.s(levels[0])==venue }.map { it.s(levels[1]) }
                val old=filter[levels[1]].orEmpty()
                if(venue!=filter[levels[0]] || old!="" && old !in choices)
                    filter=defaults+(levels[0] to venue)
            }
            if(stage==1 && list.none { it.s("id")==room.s("id") }) {
                problem="该日期房间未开放";times=emptyList();starts=emptyList()
            }else setTimes()
        }
    }
    init { refresh() }
    fun records(more:Boolean=false) {
        val from=if(more) cursor else "0"
        launch(load={api.history(from)}) { data ->
            val list=data.rows("reserveList")
            history=((if(more) history.orEmpty() else emptyList())+list).distinctBy { it.s("id") }
            cursor=list.lastOrNull()?.s("id")?.takeIf { it!=from && data.optBoolean("exitNextPage") }.orEmpty()
        }
    }
    fun open(r:JSONObject){
        val today=LocalDate.now(china)
        val range=r.optInt("reserveBeforeDay",config.optInt("reserveBeforeDay",1)).coerceIn(0,366)
        dates=(0..range).map { today.plusDays(it.toLong()).toString() }
        val day=date.toString().takeIf { it in dates } ?: dates.first()
        launch(load={api.grid(r.s("id"),day)}) {
            clearSelection();room=r;grid=it;stage=1;date=LocalDate.parse(day);setTimes()
        }
    }
    fun enter(){
        val t=slot;val id=room.s("id")
        clearSelection();stage=1
        launch(load={api.grid(id,t.day,t)}) { grid=it;stage=2;if(!it.valid)mode=2 }
    }
    private var requested:Slot?=null
    fun quick(){
        val t=if(stage==2)requested ?: slot else slot
        requested=t
        val scope=filter
        clearRoom()
        launch(load={
            val r=api.match(scope,t)
            val actual=t.copy(start=clock(r.s("startTime")).ifBlank {t.start},end=clock(r.s("endTime")).ifBlank {t.end})
            check(r.s("roomId")!="" && r.s("seatNum")!=""){"暂无匹配座位"}
            val map=api.grid(r.s("roomId"),actual.day,actual)
            val seat=map.seats.singleOrNull { it.num.trimStart('0')==r.s("seatNum").trimStart('0') }
            check(seat?.status()=="可预约"){"匹配座位已失效，请重新匹配"}
            Triple(r,actual,map)
        }) { (r,actual,map) ->
            // 匹配结果可能只给出房间编号，按同一编号补齐展示位置。
            rooms.firstOrNull { it.s("id")==r.s("roomId") }?.let { detail ->
                levels.forEach { if(r.s(it).isBlank())r.put(it,detail.s(it)) }
            }
            room=r;grid=map;slot=actual;stage=2;selected=map.seats.first { it.num.trimStart('0')==r.s("seatNum").trimStart('0') }.num;focus=selected
        }
    }
    fun ask(r:JSONObject,num:String,t:Slot,quick:Boolean=false) {
        val id=r.s(if(quick) "roomId" else "id")
        if(id.isBlank() || num.isBlank()) { problem="座位信息不完整"; return }
        prompt=Prompt("确认预约","",BookingSummary(num,r.place,t)) { submit("预约") { api.reserve(id,num,t,quick) } }
    }
    private fun submit(action:String,run:()->Unit) {
        launch(true,run) { clearRoom(); notice=action+"成功";refresh() }
    }
    fun action(r:JSONObject,key:String,title:String) {
        if(key=="cancel"){
            val slot=recordSlot(r.s("startTime"),r.s("endTime"))
            prompt=Prompt("取消预约","",BookingSummary(r.s("seatNum"),r.place,slot,true)){
                submit(title){api.action(key,r)}
            }
            return
        }
        prompt=Prompt(title,r.place+" · "+r.s("seatNum")+" 号"+if(key=="sign") "\n请在到馆后按馆方要求签到" else "") {
            submit(title) { api.action(key,r) }
        }
    }
    fun resetSearch() {
        cancelRead()
        books=emptyList()
        page=0
        count=0
    }
    fun search(next:Int=1) {
        val q=keyword.trim()
        val type=kind
        launch(load={api.search(q,type,next)}) { (rows,total) ->
            books=if(next==1) rows else books+rows
            page=next
            count=if(rows.isEmpty()) books.size else total
        }
    }
    fun detail(v:Volume)=launch(load={api.detail(v)}) { prompt=Prompt(v.title,it) }
}

internal fun validRange(start:String,end:String,minHours:Double,maxHours:Double,pauses:List<Pair<String,String>>):Boolean {
    if(start.isBlank() || end<=start)return false
    val minutes=(LocalTime.parse(end).toSecondOfDay()-LocalTime.parse(start).toSecondOfDay())/60
    return minutes>=minHours*60 && (maxHours<=0 || minutes<=maxHours*60) &&
        pauses.none { (a,b)->a.isNotBlank() && a<end && b>start }
}

@Composable
internal fun LibraryScreen(m:LibraryModel,secondary:Boolean,bottom:Dp,back:()->Unit) = with(m) {
    val feedback=LocalFeedback.current
    LaunchedEffect(notice) {
        if(notice.isNotBlank()) {
            feedback.show(notice,if(notice.endsWith("成功")) FeedbackKind.Success else FeedbackKind.Failure)
            notice=""
        }
    }
    ChildBack(child,writing,::close) {
        val density=LocalDensity.current
        val keyboard=WindowInsets.ime.getBottom(density)>0
        val bar=if(keyboard)0.dp else WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
        val clearance=if(keyboard)0.dp else bottom+bar
        // 顶部操作固定在安全区内，底部仅在列表末尾留出导航和提交按钮的高度。
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .imePadding().padding(horizontal=16.dp)) {
            val available=(maxHeight-if(full)bar else clearance).coerceAtLeast(0.dp)
            val fraction by androidx.compose.animation.core.animateFloatAsState(when {
                full -> 1f
                available<420.dp -> .18f
                stage==2 -> .59f
                else -> .36f
            },androidx.compose.animation.core.tween(450),label="模型高度")
            Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(!full)Row(verticalAlignment=Alignment.CenterVertically) {
                    if(child || secondary)CampusBackButton { if(child)close() else if(!writing)back() }
                    Text(if(history!=null)"预约历史" else "图书馆",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    if(tab!=2 && history==null)CampusIconAction("预约历史",{records()},!busy){
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_library_history),null,Modifier.size(22.dp))
                    }
                    CampusRefreshAction("刷新",::refresh,!busy)
                }
                val level=if(tab==1)floor else if(tab==0)filter[levels[1]].orEmpty() else ""
                LibraryScene(grid,room.place,floorNumber(level).takeIf { it in 1..4 && tab==1 } ?: 0,
                    mode==1,stage==2,selected,focus,full,{full=!full},{ if(tab==1 && !busy)selected=it },
                    Modifier.fillMaxWidth().height(if(full)available else minOf(available*fraction,(available-206.dp).coerceAtLeast(44.dp)))
                        .campusGlass(20.dp).clip(RoundedCornerShape(20.dp)))
                if(!full){
                    if(history==null && stage!=2)CampusRecordTabs(listOf("快速预约","座位预约","馆藏查询"),tab,!writing,::changeTab)
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(problem!="")Text(problem,color=MaterialTheme.colorScheme.error)
                    Box(Modifier.weight(1f).fillMaxWidth()){
                        val confirm=stage==2 && history==null
                        var actionHeight by remember { mutableStateOf(68.dp) }
                        key(tab,stage,history!=null){
                            LibraryList(m,clearance+12.dp+if(confirm)actionHeight else 0.dp)
                        }
                        if(confirm)CampusActionButton(
                            if(selected=="")"请选择座位" else "确认预约 · "+selected+" 号",
                            {ask(room,selected,slot,tab==0)},
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom=clearance)
                                .onSizeChanged { actionHeight=with(density){it.height.toDp()} }.padding(vertical=8.dp),
                            !busy && selected!="" && problem=="")
                    }
                }
            }
        }
    }
    prompt?.let { p ->
        val cancel=p.booking?.cancelling==true
        CampusGlassAlertDialog(onDismissRequest={prompt=null},title={ Text(p.title) },text={
            if(p.booking!=null) BookingDetails(p.booking) else Text(p.body)
        },dismissButton={
            if(p.confirm!=null)TextButton({prompt=null}) {
                Text(if(cancel)"保留预约" else if(p.booking!=null)"返回修改" else "取消")
            }
        },confirmButton={
            TextButton({prompt=null;p.confirm?.invoke()}) {
                Text(if(cancel)"确认取消" else if(p.confirm==null)"关闭" else p.title,
                    color=when { cancel->MaterialTheme.colorScheme.error;p.booking!=null->CampusActionGreen;else->LocalContentColor.current })
            }
        })
    }
}


@Composable private fun LibraryList(m:LibraryModel,tail:Dp) = with(m) {
    val focusManager=LocalFocusManager.current
    var picker by remember { mutableStateOf("") }
    val ready=!busy && problem.isBlank()
    val visible=rooms.filter { it.s(levels[0])==building && it.s(levels[1])==floor }
    val matches=grid?.seats.orEmpty().filter { query.trim() in it.num }
    val empty=when {
        !ready -> ""
        history!=null -> if(history.isNullOrEmpty())"暂无预约" else ""
        tab==1 && stage==0 && visible.isEmpty() -> "暂无阅览室"
        tab==1 && stage==2 && matches.isEmpty() -> "暂无座位"
        tab==2 && page>0 && books.isEmpty() -> "暂无馆藏"
        else -> ""
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=tail),verticalArrangement=recordSpacing(empty!="",12.dp)) {
        if(tab!=2 && (stage==0 || history!=null)){
            items(history ?: current) { r ->
                val status=r.optInt("status",-1)
                val start=Instant.ofEpochMilli(r.optLong("startTime")).atZone(china)
                CampusRecordSummary("座位 "+r.s("seatNum"),mapOf(0 to "待签到",1 to "使用中",2 to "已退座",
                    3 to "暂离",5 to "弹性签到",7 to "已结束")[status] ?: "其他",r.place,"",
                    start.toLocalDate().toString()+"  "+clock(r.s("startTime"))+"–"+clock(r.s("endTime")))
                if(history==null) FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(status==0) CampusGlassButton("取消预约",{action(r,"cancel","取消预约")},enabled=ready,compact=true)
                    if(status in listOf(0,5)) CampusGlassButton("签到",{action(r,"sign","签到")},enabled=ready,compact=true)
                    if(status in listOf(1,3,5)) CampusGlassButton("退座",{action(r,"signback","退座")},enabled=ready,compact=true)
                }
            }
        }
        when {
            history!=null -> if(cursor!="")item { CampusGlassButton("加载更多",{records(true)},enabled=!busy) }
            tab==2 -> {
                item {
                CampusTextField(keyword,{resetSearch();keyword=it},"检索馆藏")
                FilterOptions("检索字段",kinds,kind) { resetSearch();kind=it }
                CampusActionButton("查询", {search()},Modifier.fillMaxWidth(),!busy && keyword.isNotBlank())
            }
            if(count>0) item { Text("共 $count 条结果") }
            items(books) { v ->
                CampusRecordSummary("馆藏","查看详情",v.title,v.info,"",Modifier.clickable(interactionSource=null,indication=null,enabled=!busy) { detail(v) })
            }
            if(books.size<count) item { CampusGlassButton("加载更多",{search(page+1)},enabled=!busy) }
            }
            tab==1 && stage==0 -> {
                val buildings=rooms.map {it.s(levels[0])}.distinct()
                val floors=rooms.filter {it.s(levels[0])==building}.map {it.s(levels[1])}.distinct()
                if(buildings.size>1)item {FilterOptions("馆舍",buildings.associateWith {it},building){ value ->
                    cancelRead();building=value;floor=rooms.filter {it.s(levels[0])==value}.map {it.s(levels[1])}.preferredFloor()
                }}
                if(floors.isNotEmpty())item { FilterOptions("楼层",floors.sortedBy(::floorNumber).associateWith { it.ifBlank {"全部"} },floor){cancelRead();floor=it} }
                items(visible){ r ->
                    CampusRecordSummary(r.s(levels[0]),r.s(levels[1]),r.s(levels[2]),
                        r.s("capacity").let { if(it=="")"" else "共 $it 个座位" },
                        listOf(r.s("statusName"),r.s("openTime")).filter { it!="" }.joinToString(" · "),
                        Modifier.clickable(interactionSource=null,indication=null,enabled=!writing){open(r)})
                }
            }
            stage==2 -> {
                if(tab==0)item {
                    QuickResult(selected,room.place,slot,!busy,::quick)
                }else{
                    item {Text(room.place+" · "+slot.toString(),style=MaterialTheme.typography.bodyMedium)}
                    item {
                        Text("空闲 "+grid?.seats?.count {it.status()=="可预约"}+"　× 已占用　– 不可用")
                        if(grid?.valid==true)CampusRecordTabs(listOf("立体","平面","列表"),mode,!busy){mode=it}
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            Box(Modifier.weight(1f)){CampusTextField(query,{query=it},"寻找座位号")}
                            val hit=matches.find {it.num==query.trim()} ?: matches.singleOrNull()
                            // 输入框顶部的 16dp 用于浮动标签，按钮与实际玻璃区域居中。
                            Box(Modifier.padding(top=16.dp).campusGlass(29.dp).padding(5.dp)){
                                CampusIconAction("查找座位",{
                                    focusManager.clearFocus()
                                    focus=hit?.num.orEmpty()
                                    if(mode==2)mode=0
                                },query.isNotBlank() && hit!=null && grid?.valid==true){
                                    Icon(painterResource(R.drawable.ic_library_search),null,Modifier.size(23.dp))
                                }
                            }
                        }
                    }
                    if(mode==2)items(matches){ c ->
                        CampusGlassButton(c.num+" 号 · "+c.status(),{selected=c.num;focus=c.num},Modifier.fillMaxWidth(),
                            c.status()=="可预约",checked=c.num==selected)
                    }
                }
            }
            else -> {
                item {
                    if(tab==1)Text(room.place,style=MaterialTheme.typography.titleMedium)
                    Column(Modifier.fillMaxWidth().campusGlass().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(if(tab==0)"预约日期 · "+dateLabel(date) else "预约日期",style=MaterialTheme.typography.titleMedium)
                        if(tab==1)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            dates.forEach { d ->
                                FilterChip(date.toString()==d,{ if(date.toString()!=d)changeDate(d) },
                                    { Text(dateLabel(LocalDate.parse(d))) },colors=campusChoiceColors())
                            }
                        }
                        if(starts.isNotEmpty() && slot.start in starts){
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                CampusGlassButton("开始\n"+slot.start,{picker="开始"},Modifier.weight(1f),enabled=ready)
                                Text("至")
                                CampusGlassButton("结束\n"+slot.end,{picker="结束"},Modifier.weight(1f),enabled=ready)
                            }
                            Text("共 "+durationLabel(slot),style=MaterialTheme.typography.bodyMedium,color=CampusActionGreen)
                        }else if(ready)Text("暂无时段")
                    }
                }
                if(tab==0)items(3){ i ->
                    val k=levels[i]
                    val options=rooms.filter { r->levels.take(i).all {filter[it].isNullOrEmpty() || filter[it]==r.s(it)} }
                        .map {it.s(k)}.filter {it!=""}.let { if(i==1)it.sortedBy(::floorNumber) else it }.associateWith {it}
                    FilterOptions(listOf("馆舍","楼层","阅览室")[i],mapOf("" to "不限")+options,filter[k].orEmpty()){v->
                        if(writing)return@FilterOptions
                        if(rooms.isNotEmpty())cancelRead()
                        filter=defaults+filter.filterKeys {it in levels.take(i)}+(k to v)
                    }
                }
                item {CampusActionButton(if(tab==0)"快速匹配" else "进入选座",{if(tab==0)quick() else enter()},
                    Modifier.fillMaxWidth(),ready && slot.start in times && slot.end in ends(slot.start))}
            }
        }
        if(empty!="")item {RecordEmpty(R.drawable.ic_service_book,empty)}
    }
    if(picker!="" && ready && starts.isNotEmpty()) {
        var draft by remember { mutableStateOf(slot) }
        var startTab by remember { mutableStateOf(picker=="开始") }
        CampusGlassAlertDialog(onDismissRequest={picker=""},title={Text("预约时段")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(dateLabel(date)+" · 共 "+durationLabel(draft))
                CampusRecordTabs(listOf("开始 "+draft.start,"结束 "+draft.end),if(startTab)0 else 1,true){startTab=it==0}
                key(startTab){
                    Column(Modifier.heightIn(max=260.dp).verticalScroll(rememberScrollState())){
                        if(startTab)FilterOptions("开始时间",starts.associateWith { it },draft.start) { start ->
                            val valid=ends(start)
                            draft=draft.copy(start=start,end=draft.end.takeIf { it in valid } ?: valid.first())
                            startTab=false
                        }else FilterOptions("结束时间",ends(draft.start).associateWith { it },draft.end) { draft=draft.copy(end=it) }
                    }
                }
            }
        },confirmButton={TextButton({clearSelection();slot=draft;picker=""}) {Text("确定")}},dismissButton={TextButton({picker=""}) {Text("取消")}})
    }
}

private fun dateLabel(date:LocalDate):String {
    val today=LocalDate.now(china)
    val title=when(date){
        today->"今天"
        today.plusDays(1)->"明天"
        else->"周"+"一二三四五六日"[date.dayOfWeek.value-1]
    }
    return "$title ${date.monthValue}月${date.dayOfMonth}日"
}
internal fun durationLabel(slot:Slot):String {
    val minutes=Duration.between(LocalTime.parse(slot.start),LocalTime.parse(slot.end)).toMinutes()
    return listOfNotNull(if(minutes>=60)"${minutes/60} 小时" else null,
        if(minutes%60!=0L)"${minutes%60} 分钟" else null).joinToString(" ")
}

@Composable private fun QuickResult(number:String,place:String,slot:Slot,enabled:Boolean,rematch:()->Unit){
    val type=MaterialTheme.typography
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Column(Modifier.weight(1f)){
                Text("待确认",style=type.labelMedium,color=muted)
                Text("$number 号",style=type.headlineSmall,color=CampusActionGreen)
            }
            Row(Modifier.campusGlassChoice(enabled,rematch).heightIn(min=48.dp).padding(horizontal=14.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Icon(painterResource(R.drawable.ic_refresh),null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
                Text("重新匹配",style=type.labelLarge,color=MaterialTheme.colorScheme.primary)
            }
        }
        Text(place.ifBlank { "阅览室信息暂缺" },style=type.titleMedium)
        HorizontalDivider()
        FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(slot.start+" – "+slot.end,style=type.titleMedium)
            Text("共 "+durationLabel(slot),style=type.bodyMedium,color=muted)
        }
        Text(dateLabel(LocalDate.parse(slot.day)),style=type.bodyMedium,color=muted)
    }
}

// 当前预约使用上海时区的毫秒时间戳，缺失时不展示误导性的 1970 年日期。
internal fun recordSlot(start:String,end:String):Slot {
    val day=start.toLongOrNull()?.takeIf { it>0 }?.let { Instant.ofEpochMilli(it).atZone(china).toLocalDate().toString() }
    return Slot(day.orEmpty(),clock(start),clock(end))
}

@Composable private fun BookingDetails(info:BookingSummary){
    val type=MaterialTheme.typography
    val colors=MaterialTheme.colorScheme
    val t=info.slot
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(if(info.number.isBlank())"座号暂缺" else info.number+" 号",style=type.headlineMedium,
            color=if(info.cancelling)colors.onSurface else CampusActionGreen)
        Text(info.place.ifBlank { "阅览室信息暂缺" },style=type.titleMedium)
        HorizontalDivider(Modifier.padding(vertical=4.dp))
        Text("预约日期",style=type.labelMedium,color=colors.onSurfaceVariant)
        Text(t.day.ifBlank { "日期暂缺" },style=type.bodyLarge)
        Text("预约时段",style=type.labelMedium,color=colors.onSurfaceVariant)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(t.start.ifBlank { "—" }+" – "+t.end.ifBlank { "—" },style=type.titleMedium)
            if(t.start.isNotBlank() && t.end>t.start)Text("共 "+durationLabel(t),style=type.bodyMedium,color=colors.onSurfaceVariant)
        }
        if(info.cancelling)Text("取消后将释放该座位，重新预约时可能已被占用。",Modifier.padding(top=6.dp),
            style=type.bodyMedium,color=colors.onSurfaceVariant)
    }
}
