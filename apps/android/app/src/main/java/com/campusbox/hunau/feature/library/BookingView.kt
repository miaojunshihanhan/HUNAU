package com.campusbox.hunau.feature.library

import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextAlign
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
import com.campusbox.hunau.R
import com.campusbox.hunau.app.*
import com.campusbox.hunau.navigation.ChildBack
import com.campusbox.hunau.ui.*
import java.time.*

@Composable internal fun LibraryList(m:LibraryModel,tail:Dp) = with(m) {
    val focusManager=LocalFocusManager.current
    var picker by remember { mutableStateOf("") }
    val ready=!busy && problem.isBlank()
    val visible=rooms.filter { it.s(levels[0])==building && it.s(levels[1])==floor }
    val matches=grid?.seats.orEmpty().filter { query.trim() in it.num }
    val empty=when {
        !ready -> ""
        history!=null -> if(history.isNullOrEmpty())"暂无预约" else ""
        tab==LibraryTab.Manual && stage==LibraryStage.Home && visible.isEmpty() -> "暂无阅览室"
        tab==LibraryTab.Manual && stage==LibraryStage.Result && matches.isEmpty() -> "暂无座位"
        tab==LibraryTab.Catalog && page>0 && books.isEmpty() -> "暂无馆藏"
        else -> ""
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=tail),verticalArrangement=recordSpacing(empty!="",12.dp)) {
        if(history!=null || (tab!=LibraryTab.Catalog && stage==LibraryStage.Home)){
            bookings(m, ready)
        }
        when {
            history!=null -> if(cursor!="")item { CampusGlassButton("加载更多",{records(true)},enabled=!busy) }
            tab==LibraryTab.Catalog -> catalog(m)
            tab==LibraryTab.Manual && stage==LibraryStage.Home -> {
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
            stage==LibraryStage.Result -> {
                if(tab==LibraryTab.Quick)item {
                    RoomSummary(room,slot,selected,!busy,::quick)
                }else{
                    item {RoomSummary(room,slot)}
                    item {
                        if(grid?.valid==true)CampusRecordTabs(listOf("立体","平面","列表"),mode.ordinal,!busy){mode=LibraryMode.entries[it]}
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            Box(Modifier.weight(1f)){CampusTextField(query,{query=it},"寻找座位号")}
                            val hit=matches.find {it.num==query.trim()} ?: matches.singleOrNull()
                            // 输入框顶部的 16dp 用于浮动标签，按钮与实际玻璃区域居中。
                            Box(Modifier.padding(top=16.dp).campusGlass(29.dp).padding(5.dp)){
                                CampusIconAction("查找座位",{
                                    focusManager.clearFocus()
                                    focus=hit?.num.orEmpty()
                                    if(mode==LibraryMode.List)mode=LibraryMode.Scene
                                },query.isNotBlank() && hit!=null && grid?.valid==true){
                                    Icon(painterResource(R.drawable.ic_library_search),null,Modifier.size(23.dp))
                                }
                            }
                        }
                    }
                    if(mode==LibraryMode.List)items(matches){ c ->
                        CampusGlassButton(c.num+" 号 · "+c.status(),{selected=c.num;focus=c.num},Modifier.fillMaxWidth(),
                            c.status()=="可预约",checked=c.num==selected)
                    }
                }
            }
            else -> {
                item {
                    if(tab==LibraryTab.Manual)Text(room.place,style=MaterialTheme.typography.titleMedium)
                    Column(Modifier.fillMaxWidth().campusGlass().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(if(tab==LibraryTab.Quick)"预约日期 · "+dateLabel(date) else "预约日期",style=MaterialTheme.typography.titleMedium)
                        if(tab==LibraryTab.Manual)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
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
                if(tab==LibraryTab.Quick)items(3){ i ->
                    val k=levels[i]
                    val options=rooms.filter { r->levels.take(i).all {filter[it].isNullOrEmpty() || filter[it]==r.s(it)} }
                        .map {it.s(k)}.filter {it!=""}.let { if(i==1)it.sortedBy(::floorNumber) else it }.associateWith {it}
                    FilterOptions(listOf("馆舍","楼层","阅览室")[i],mapOf("" to "不限")+options,filter[k].orEmpty()){v->
                        if(writing)return@FilterOptions
                        if(rooms.isNotEmpty())cancelRead()
                        filter=defaults+filter.filterKeys {it in levels.take(i)}+(k to v)
                    }
                }
                if(tab==LibraryTab.Manual)item {CampusActionButton("进入选座",::enter,
                    Modifier.fillMaxWidth(),ready && slot.start in times && slot.end in ends(slot.start))}
            }
        }
        if(empty!="")item {RecordEmpty(R.drawable.ic_service_book,empty)}
    }
    if(picker!="" && ready && starts.isNotEmpty()) {
        TimeDialog(m,picker=="开始"){picker=""}
    }
}

internal fun dateLabel(date:LocalDate):String {
    val today=LocalDate.now(china)
    val title=when(date){
        today->"今天"
        today.plusDays(1)->"明天"
        else->"周"+"一二三四五六日"[date.dayOfWeek.value-1]
    }
    return "$title ${date.monthValue}月${date.dayOfMonth}日"
}
@Composable private fun RoomSummary(room:LibraryRoom,slot:Slot,number:String?=null,enabled:Boolean=false,rematch:()->Unit={}){
    val type=MaterialTheme.typography
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(number!=null)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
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
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Text(room.s(levels[0]),Modifier.weight(1f),style=type.bodyMedium,color=muted)
            room.s(levels[1]).takeIf { it.isNotBlank() }?.let {
                Text(it,Modifier.campusGlass(12.dp).padding(horizontal=10.dp,vertical=4.dp),style=type.labelLarge)
            }
        }
        Text(room.s(levels[2]).ifBlank { "阅览室信息暂缺" },style=type.titleLarge)
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(dateLabel(LocalDate.parse(slot.day)),style=type.bodyMedium,color=muted)
            Column(horizontalAlignment=Alignment.End){
                Text(slot.start+" – "+slot.end,style=type.titleMedium,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace)
                Text("共 "+durationLabel(slot),style=type.bodyMedium,color=muted)
            }
        }
    }
}

@Composable internal fun BookingDetails(info:BookingSummary){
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
