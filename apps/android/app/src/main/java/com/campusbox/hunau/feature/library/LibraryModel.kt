package com.campusbox.hunau.feature.library

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.*

internal class LibraryModel(private val repository: LibraryRepository, private val io: CoroutineDispatcher = Dispatchers.IO):ViewModel() {
    constructor(session: CampusSession) : this(LibraryRepository(session))
    private val api = repository.api
    var tab by mutableStateOf(LibraryTab.Quick)
    var busy by mutableStateOf(false)
    var writing by mutableStateOf(false)
    var problem by mutableStateOf("")
    var notice by mutableStateOf("")
    var prompt by mutableStateOf<Prompt?>(null)
    var filter by mutableStateOf(defaults)
    var date by mutableStateOf(LocalDate.now(china))
    var times by mutableStateOf<List<String>>(emptyList())
    var slot by mutableStateOf(Slot(date.toString(),"",""))
    var rooms by mutableStateOf<List<LibraryRoom>>(emptyList())
    var current by mutableStateOf<List<BookingRecord>>(emptyList())
    var history by mutableStateOf<List<BookingRecord>?>(null)
    var cursor by mutableStateOf("")
    var grid by mutableStateOf<Layout?>(null)
    var room by mutableStateOf(LibraryRoom())
    var keyword by mutableStateOf("")
    var kind by mutableStateOf("title")
    var books by mutableStateOf<List<Volume>>(emptyList())
    var page by mutableIntStateOf(0)
    var count by mutableIntStateOf(0)
    private var job:Job?=null
    var config by mutableStateOf(JSONObject())
    var liveData by mutableStateOf(JSONObject())
    var stage by mutableStateOf(LibraryStage.Home)
    var full by mutableStateOf(false)
    var mode by mutableStateOf(LibraryMode.Scene)
    var selected by mutableStateOf("")
    var focus by mutableStateOf("")
    var query by mutableStateOf("")
    var dates by mutableStateOf<List<String>>(emptyList())
    var building by mutableStateOf("")
    var floor by mutableStateOf("")
    val child get()=stage!=LibraryStage.Home || history!=null || full
    fun cancelRead(){
        if(writing)return
        job?.cancel();busy=false;problem=""
    }
    fun clearSelection(){
        selected="";focus="";query="";mode=LibraryMode.Scene
        if(tab==LibraryTab.Quick) { if(stage==LibraryStage.Result)requested?.let {slot=it};stage=LibraryStage.Home;grid=null }
    }
    fun clearRoom(){clearSelection();stage=LibraryStage.Home;grid=null;full=false;room=LibraryRoom()}
    fun close() {
        if(writing)return
        if(full){full=false;return}
        cancelRead()
        when {
            history!=null -> history=null
            tab==LibraryTab.Manual && stage==LibraryStage.Result -> {clearSelection();stage=LibraryStage.Time}
            else -> { clearRoom();if(tab==LibraryTab.Manual && rooms.isEmpty()){date=LocalDate.now(china);refresh()} }
        }
    }
    fun changeTab(i:Int) {
        if(writing || i==tab.ordinal)return
        cancelRead();clearRoom();history=null;tab=LibraryTab.entries[i];date=LocalDate.now(china);refresh()
    }
    var starts by mutableStateOf<List<String>>(emptyList())
        private set
    fun ends(start:String):List<String> {
        val dayKey=dayPrefix()
        val pauses=config.rows("commonPauseTimes")+config.optJSONObject("commonTimeConfig")?.rows(dayKey+"PauseTimes").orEmpty()+
            (if(tab==LibraryTab.Quick)liveData.rows("commonPauseTimes") else emptyList())
        val breaks=pauses.map { clock(it.s("startTime")) to clock(it.s("endTime")) }
        return times.filter { end -> validRange(start,end,config.optDouble("minReserveDuration",0.0),
            config.optDouble("reserveDuration",0.0),breaks) }
    }
    private fun dayPrefix()=listOf("mon","tues","wed","thur","fri","sat","sun")[date.dayOfWeek.value-1]
    fun setTimes(){
        val hours=config.optJSONObject("commonTimeConfig")
        val key=dayPrefix()
        fun limit(k:String,fallback:String):String {
            val raw=if(tab==LibraryTab.Quick) liveData.s(k.replaceFirstChar {it.lowercase()}) else hours?.s(key+k).orEmpty()
            return clock(raw).ifBlank {fallback}
        }
        val start=LocalTime.parse(limit("StartTime","00:00")).toSecondOfDay()/60
        val end=LocalTime.parse(limit("EndTime","00:00")).toSecondOfDay()/60
        if(end<=start || limit("StartTime","").isEmpty()){times=emptyList();starts=emptyList();slot=Slot(date.toString(),"","");return}
        val now=ZonedDateTime.now(china)
        times=(start..end step config.optInt("timeUnit",30).coerceIn(1,1440)).map {
            LocalTime.of(it/60,it%60)
        }.filter { it.minute%30==0 && date.atTime(it).atZone(china)>=now }.map { it.toString() }
        starts=times.filter { ends(it).isNotEmpty() }
        val first=starts.firstOrNull().orEmpty()
        val last=ends(first).take(4).lastOrNull().orEmpty()
        if(slot.day!=date.toString() || slot.start !in times || slot.end !in ends(slot.start))
            slot=Slot(date.toString(),first,last)
    }
    private fun <T> launch(write:Boolean=false,verifySign:Boolean=false,load:()->T,done:(T)->Unit) {
        if(writing) return
        job?.cancel()
        busy=true
        writing=write
        problem=""
        job=viewModelScope.launch {
            try {
                val value=withContext(io) { if(write) load() else readRequest { load() } }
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
                if(!write && tab==LibraryTab.Quick && stage==LibraryStage.Home && problem in listOf("暂无匹配座位","匹配座位已失效，请重新匹配")) {
                    notice=problem;problem=""
                }
                if(write) {
                    clearRoom()
                    notice=problem
                    // 签到写入结果不明时只回读预约，不重发签到。
                    if(verifySign && e !is IllegalStateException && e !is SessionExpired) refresh()
                    else if(verifySign) problem=""
                }
            }
        }
    }
    fun changeDate(day:String){
        date=LocalDate.parse(day);times=emptyList();starts=emptyList();refresh()
    }
    fun refresh(){
        if(history!=null){records();return}
        if(tab==LibraryTab.Catalog){if(keyword.isNotBlank())search();return}
        if(stage==LibraryStage.Result && tab==LibraryTab.Manual){enter();return}
        if (stage == LibraryStage.Result && tab == LibraryTab.Quick) {
            // 刷新只核验当前匹配。保留房间、实际时段和座位，只有“重新匹配”可以换座。
            val id = room.id
            val actual = slot
            val number = selected
            launch(load = { api.grid(id, actual.day, actual) }) { updated ->
                grid = updated
                if (!updated.availableMatch(number)) problem = "匹配座位已失效，请重新匹配"
            }
            return
        }
        val quick=tab==LibraryTab.Quick
        if(quick)clearRoom()
        if(stage==LibraryStage.Home){rooms=emptyList();times=emptyList();starts=emptyList()}
        val day=date.toString()
        launch(load={
            val index=api.index()
            val live=if(quick)api.live() else JSONObject()
            Triple(index,live,repository.rooms(live.s("ymd").ifBlank { live.s("day") }.ifBlank {day}))
        }) { (index,live,list) ->
            current=index.rows("curReserves").map { it.booking() }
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
            if(stage==LibraryStage.Time && list.none { it.s("id")==room.s("id") }) {
                problem="该日期房间未开放";times=emptyList();starts=emptyList()
            }else setTimes()
        }
    }
    init { refresh() }
    fun records(more:Boolean=false) {
        val from=if(more) cursor else "0"
        launch(load={api.history(from)}) { data ->
            val list=data.rows("reserveList").map { it.booking() }
            history=((if(more) history.orEmpty() else emptyList())+list).uniqueBookings()
            cursor=list.lastOrNull()?.id?.takeIf { it!=from && data.optBoolean("exitNextPage") }.orEmpty()
        }
    }
    fun open(r:LibraryRoom){
        val today=LocalDate.now(china)
        val range=(r.advance ?: config.optInt("reserveBeforeDay",1)).coerceIn(0,366)
        dates=(0..range).map { today.plusDays(it.toLong()).toString() }
        val day=date.toString().takeIf { it in dates } ?: dates.first()
        launch(load={api.grid(r.s("id"),day)}) {
            clearSelection();room=r;grid=it;stage=LibraryStage.Time;date=LocalDate.parse(day);setTimes()
        }
    }
    private fun stillAvailable(t:Slot):Boolean {
        if(t.start in starts && t.end in ends(t.start) && LocalDate.parse(t.day).atTime(LocalTime.parse(t.start)).atZone(china)>=ZonedDateTime.now(china))return true
        notice="时段已失效，请重新选择"
        return false
    }
    fun enter(){
        if(!stillAvailable(slot))return
        val t=slot;val id=room.s("id")
        clearSelection();stage=LibraryStage.Time
        launch(load={api.grid(id,t.day,t)}) { grid=it;stage=LibraryStage.Result;if(!it.valid)mode=LibraryMode.List }
    }
    private var requested:Slot?=null
    fun quick(){
        val t=if(stage==LibraryStage.Result)requested ?: slot else slot
        if(!stillAvailable(t))return
        requested=t
        val scope=filter
        if (stage != LibraryStage.Result) clearRoom()
        val candidates = rooms
        launch(load = { repository.match(scope, t, candidates) }) { result ->
            room = result.room
            slot = result.slot
            grid = result.grid
            stage = LibraryStage.Result
            selected = result.number
            focus = selected
        }
    }
    fun ask(r:LibraryRoom,num:String,t:Slot,quick:Boolean=false) {
        val id=r.id
        if(id.isBlank() || num.isBlank()) { problem="座位信息不完整"; return }
        prompt=Prompt("确认预约","",BookingSummary(num,r.place,t)) { submit("预约") { api.reserve(id,num,t,quick) } }
    }
    private fun submit(action:String,verifySign:Boolean=false,run:()->Unit) {
        launch(true,verifySign=verifySign,load=run) { clearRoom(); notice=action+"成功";refresh() }
    }
    fun action(r:BookingRecord,key:String,title:String) {
        if(key=="sign"){
            if(!busy && history==null && r.status==0 && r in current) submit(title,verifySign=true){api.action(key,r)}
            return
        }
        if(key=="cancel"){
            val slot=recordSlot(r.startTime,r.endTime)
            prompt=Prompt("取消预约","",BookingSummary(r.number,r.place,slot,true)){
                submit(title){api.action(key,r)}
            }
            return
        }
        prompt=Prompt(title,r.place+" · "+r.number+" 号") {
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
    fun detail(v:Volume)=launch(load={api.detail(v)}) { prompt=Prompt(v.title,"",detail=it) }
}
