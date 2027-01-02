package com.campusbox.hunau.feature.timetable

import com.campusbox.hunau.ui.*
import com.campusbox.hunau.R
import androidx.compose.ui.res.painterResource
import com.campusbox.hunau.ui.campusGlass
import com.campusbox.hunau.ui.CampusBackButton

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import org.json.*
import java.time.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope

/**
 * @brief 显示课程安排并提供课表导入入口
 * @param 无
 * @return 无
 */
@Composable
internal fun TimetableScreen(model: TimetableViewModel, bottomClearance: Dp, showBack: Boolean = false, back: () -> Unit = {}) {
    val green = MaterialTheme.colorScheme.primary
    if (showBack) CampusBackButton(back)
    val ctx = LocalContext.current
    val state = model.state
    val imported = state.imported
    val message = state.message
    var menu by rememberSaveable { mutableStateOf<TimetableMenu?>(null) }
    val feedback = LocalFeedback.current
    var adjusting by remember { mutableStateOf<Adjustment?>(null) }
    LaunchedEffect(message) {
        if (message.isNotBlank()) {
            menu = null
            feedback.show(message,FeedbackKind.Failure)
            model.clearMessage()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importSchedule(uri)
    }
    val today by produceState(LocalDate.now(campusZone)) {
        while (true) {
            val now = ZonedDateTime.now(campusZone)
            value = now.toLocalDate()
            kotlinx.coroutines.delay(Duration.between(now,value.plusDays(1).atStartOfDay(campusZone)).toMillis().coerceAtLeast(1L))
        }
    }
    val data = state.term
    val current = data?.week(today)
    // 调停课和撤销只更新课次，保留正在浏览的周次。重新导入课表时再初始化。
    val pagerKey = state.original ?: data
    val pager = key(pagerKey) {
        rememberPagerState(initialPage = if (data != null && current != null && current in 1..data.weeks) current - 1 else 0) { data?.weeks ?: 1 }
    }
    val scope = rememberCoroutineScope()
    val shown = pager.currentPage + 1
    val inTerm = data != null && current != null && current in 1..data.weeks
    adjusting?.let { mode ->
        state.original?.let { term ->
            ChangeEditor(term,state.changes,shown,mode,{ adjusting=null }) { model.adjust(state,it) }
        }
    }
    var reminder by rememberSaveable { mutableStateOf(false) }
    var widgets by rememberSaveable { mutableStateOf(false) }
    ReminderSettings(reminder) { reminder = false }
    if (widgets) AddCourseWidgetDialog { widgets = false }
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(interactionSource = null, indication = null, enabled = inTerm, onClickLabel = "回到当前周") {
            current?.let { scope.launch { pager.animateScrollToPage(it - 1) } }
        }) {
            Text("${today.year}/${today.monthValue}/${today.dayOfMonth}", style = MaterialTheme.typography.headlineSmall.copy(fontSize=22.sp), color = ink)
            if (current != null) {
                val context = when {
                    current < 1 -> "　学期未开始"
                    current > data.weeks -> "　学期已结束"
                    current != shown -> "　今天是第${current}周"
                    else -> ""
                }
                Text("第${shown}周$context", style = MaterialTheme.typography.bodyMedium, color = ink)
            }
        }
        Box {
            Row {
                com.campusbox.hunau.ui.CampusIconAction("导入课表", { menu = TimetableMenu.Import }) {
                    Canvas(Modifier.size(24.dp)) {
                        fun point(x: Int, y: Int) = Offset(size.width * x / 24f, size.height * y / 24f)
                        fun line(x: Int, y: Int, endX: Int, endY: Int) =
                            drawLine(Color.Black, point(x, y), point(endX, endY), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                        line(12, 3, 12, 15)
                        line(7, 10, 12, 15)
                        line(12, 15, 17, 10)
                        line(5, 20, 19, 20)
                    }
                }
                CampusIconAction("更多选项", { menu = TimetableMenu.More }) {
                    Canvas(Modifier.size(24.dp)) {
                        for (y in listOf(5f, 12f, 19f))
                            drawCircle(Color.Black, 2.dp.toPx(), Offset(size.width / 2, y.dp.toPx()))
                    }
                }
            }
            if (menu != null) {
                var afterClose by remember { mutableStateOf<(() -> Unit)?>(null) }
                var closing by remember { mutableStateOf(false) }
                val gutter = 24.dp
                val gutterPx = with(LocalDensity.current) { gutter.roundToPx() }
                Popup(
                    alignment = AbsoluteAlignment.TopRight,
                    offset = IntOffset(gutterPx, -gutterPx),
                    onDismissRequest = { closing = true },
                    properties = PopupProperties(focusable = true)
                ) {
                    val progress = remember { Animatable(0f) }
                    val opacity = remember { Animatable(1f) }
                    LaunchedEffect(closing) {
                        if (closing) {
                            coroutineScope {
                                launch { progress.animateTo(0f, tween(160)) }
                                opacity.animateTo(0f, tween(160))
                            }
                            menu = null
                            afterClose?.invoke()
                        } else {
                            progress.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 420f))
                        }
                    }
                    Box {
                        Spacer(Modifier.matchParentSize().clickable(
                            interactionSource = null, indication = null
                        ) { closing = true })
                        Column(
                            Modifier.graphicsLayer {
                                transformOrigin = TransformOrigin(1f - gutterPx / size.width, gutterPx / size.height)
                                scaleX = 0.92f + 0.08f * progress.value
                                scaleY = scaleX
                                alpha = opacity.value
                            }.padding(gutter).width(272.dp)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp))
                                .campusGlass(28.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (menu == TimetableMenu.More) {
                                Text("更多选项", style = MaterialTheme.typography.titleLarge, color = green)
                                Adjustment.entries.forEach { mode ->
                                    if (mode != Adjustment.History || state.changes.isNotEmpty()) {
                                        DropdownMenuItem(text = { Text(mode.title) }, leadingIcon = {
                                            Icon(painterResource(mode.icon),null,tint=green)
                                        }, onClick = { afterClose = {
                                            if (state.original == null) feedback.show("请先导入课表",FeedbackKind.Failure)
                                            else adjusting = mode
                                        }; closing = true })
                                    }
                                }
                                DropdownMenuItem(text = { Text("课程通知") }, leadingIcon = {
                                    Icon(androidx.compose.ui.res.painterResource(com.campusbox.hunau.R.drawable.ic_course), null, tint = Color.Black)
                                }, onClick = { afterClose = { reminder = true }; closing = true })
                                DropdownMenuItem(text = { Text("添加桌面卡片") }, leadingIcon = {
                                    Icon(androidx.compose.ui.res.painterResource(com.campusbox.hunau.R.drawable.ic_course_widget), null, tint = Color.Black)
                                }, onClick = { afterClose = { widgets = true }; closing = true })
                
                            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("导入课表", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = green)
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("上次导入", style = MaterialTheme.typography.labelMedium)
                                        Text(imported.ifEmpty { "尚未导入" }, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                TextButton(onClick = model::importAcademic, enabled = model.completed == null, modifier = Modifier.fillMaxWidth()) {
                                    Text(model.completed?.let { "正在导入  $it / 20 周" } ?: "从教务导入", Modifier.fillMaxWidth())
                                }
                                HorizontalDivider()
                                TextButton(onClick = {
                                    menu = null
                                    pick.launch(arrayOf("*/*"))
                                }, enabled = model.completed == null, modifier = Modifier.fillMaxWidth()) {
                                    Text("从Wakeup课程表备份导入", Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (data == null || current == null) return
    val times = remember { periods(ctx) }
    fun time(node: Int, key: String) = times[node]?.let {
        if (key == "startTime") it.start.toString() else it.end.toString()
    }.orEmpty()
    var detail by remember(data) { mutableStateOf<Lesson?>(null) }
    val request = LocalCourseLink.current
    val link = request.value
    LaunchedEffect(link, data) {
        if (link != null) {
            val week = link.first.takeIf { it in 1..data.weeks } ?: current.coerceIn(1,data.weeks)
            pager.scrollToPage(week-1)
            detail = data.occurrences(week,times).find { it.key == link.second }?.lesson?.inWeek(week)
            request.value = null
        }
    }
    key(pagerKey) {
        HorizontalPager(state=pager, modifier=Modifier.fillMaxSize(), verticalAlignment=Alignment.Top) { page ->
            TimetableLayout(data, page+1, today, times, bottomClearance) { detail = it.inWeek(page+1) }
        }
    }
    detail?.let { c ->
        val date = data.dateOf(c)
        val finish = c.node+c.length-1
        val clock = if (c.node in times && finish in times) "  ${time(c.node,"startTime")}–${time(finish,"endTime")}" else ""
        CampusGlassAlertDialog(onDismissRequest = { detail = null }, title = { Text(c.name) },
            text = {
                Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    listOf(
                        Triple(R.drawable.ic_timer,"上课时间","${date.caption()}  第${c.node}–${finish}节$clock"),
                        Triple(R.drawable.ic_course_location,"上课地点",c.room.ifBlank { "待定" }),
                        Triple(R.drawable.ic_course_teacher,"上课老师",c.teacher.ifBlank { "待定" })
                    ).forEach { (icon,label,value) ->
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(icon),label,Modifier.size(22.dp),tint=green)
                            Text(value)
                        }
                    }
                }
            },
            dismissButton = {
                if (state.original != null) TextButton(onClick = {
                    model.adjust(state, state.changes + c.stopChange())
                    detail = null
                }) { Text("停课", color = MaterialTheme.colorScheme.error) }
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
}

private enum class TimetableMenu { Import, More }

private fun LocalDate.caption() = "${monthValue}月${dayOfMonth}日 周${"一二三四五六日"[dayOfWeek.value-1]}"

private enum class Adjustment(val title: String, val icon: Int) {
    Move("调课",R.drawable.ic_course_swap),
    Stop("停课",R.drawable.ic_library_pause),
    History("调整记录",R.drawable.ic_library_history)
}

@Composable
private fun <T> ScheduleChoice(label: String, value: T, options: List<T>, format: (T)->String,
                               modifier: Modifier = Modifier, select: (T)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton({ expanded=true },Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),
            border=BorderStroke(1.dp,CampusActionGreen.copy(alpha=.55f)),
            colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.primary),
            contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label,style=MaterialTheme.typography.labelMedium)
                Text(format(value),style=MaterialTheme.typography.bodyLarge)
            }
            Text("▾")
        }
        DropdownMenu(expanded,{ expanded=false },Modifier.heightIn(max=320.dp),
            containerColor=MaterialTheme.colorScheme.surface) {
            options.forEach { item ->
                val active = item == value
                DropdownMenuItem({ Text(format(item),color=if(active) Color.White else MaterialTheme.colorScheme.primary) },
                    { expanded=false; select(item) },
                    modifier=Modifier.background(if(active) CampusActionGreen else Color.Transparent))
            }
        }
    }
}

@Composable
private fun ChangeEditor(term: Term, rules: List<Change>, week: Int, mode: Adjustment, close: () -> Unit, save: (List<Change>) -> Unit) {
    val ctx = LocalContext.current
    val times = remember { periods(ctx) }
    val applied = remember(term,rules) { term.adjust(rules) }
    val available = remember(term,rules) { term.adjustable(rules) }
    val stop = mode == Adjustment.Stop
    val green = MaterialTheme.colorScheme.primary
    var batch by remember { mutableIntStateOf(0) }
    val single = batch == 0
    val range = !single && stop
    val allWeeks = (1..term.weeks).toList()
    val days = (1..7).toList()
    fun weekday(day: Int) = "周${"一二三四五六日"[day-1]}"
    fun weekText(w: Int) = "第${w}周"
    fun slot(n: Int,length: Int) = if (length==1) "第${n}节" else "第$n–${n+length-1}节"
    fun at(w: Int,d: Int) = term.start.plusWeeks(w-1L).plusDays(d-1L)
    fun summary(c: Lesson) = "${c.name} · 第${c.first}周 ${weekday(c.day)} ${slot(c.node,c.length)}"
    val groups = remember(available) { available.byCourseName() }
    val courses = groups.keys.toList()
    var selected by remember(groups) { mutableStateOf(courses.firstOrNull { groups[it]?.any { row -> row.first==week } == true } ?: courses.firstOrNull()) }
    val original = if (single) groups[selected].orEmpty() else available
    val weeks = if (range) allWeeks else original.map { it.first }.distinct()
    var fromWeek by remember(selected,batch,weeks) { mutableIntStateOf(week.takeIf { it in weeks } ?: weeks.firstOrNull() ?: 1) }
    val daysHere = if (range) days else original.filter { it.first==fromWeek }.map { it.day }.distinct()
    val sessions = original.filter { it.first==fromWeek }
    var chosen by remember(selected,batch,sessions) { mutableStateOf(sessions.firstOrNull()) }
    val course = chosen
    var dayChoice by remember(batch,fromWeek,daysHere) { mutableIntStateOf(daysHere.firstOrNull() ?: 1) }
    val fromDay = if (single) course?.day ?: 1 else dayChoice
    fun sessionText(row: Lesson): String {
        val label = "${weekday(row.day)} ${slot(row.node,row.length)}"
        return if (sessions.count { it.day==row.day && it.node==row.node && it.length==row.length }>1)
            "$label · ${row.teacher} ${row.room}" else label
    }
    val date = at(fromWeek,fromDay)
    var newWeek by remember(date,batch,course) { mutableIntStateOf(fromWeek) }
    var newDay by remember(date,batch,course) { mutableIntStateOf(fromDay) }
    val target = at(newWeek,newDay)
    var node by remember(course,batch) { mutableStateOf<Int?>(null) }
    val rows = if (range) applied.term.instances().filter { term.dateOf(it) in date..target }
        else if (single) listOfNotNull(course) else sessions.filter { it.day==fromDay }
    val draft = Change(rows,target.takeUnless { stop },node,"",date.takeIf { range },target.takeIf { range })
    val valid = rows.isNotEmpty() && (stop || date!=target || (single && node!=null && node!=course?.node))
    var confirm by remember { mutableStateOf(false) }
    fun commit() { save(rules+draft); close() }

    CampusGlassDialog(close) {
        Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(mode.icon),null,tint=green)
                Text(mode.title,style=MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if (mode == Adjustment.History) {
                    if (rules.isEmpty()) Text("暂无调整")
                    rules.asReversed().forEach { rule ->
                        val status = when(rule) {
                            in applied.pending -> "待处理"
                            in applied.conflicts -> "时间冲突"
                            else -> "已生效"
                        }
                        Text((if (rule.target==null) "停课" else "调课")+" · "+status,color=green)
                        if (rule.from!=null) Text("${rule.from} 至 ${rule.until}")
                        rule.rows.forEach {
                            Text(summary(it))
                            if (rule.target!=null) Text("→ "+summary(term.destination(it,rule)),color=green)
                        }
                        TextButton({ save(rules-rule) }) { Text("撤销调整") }
                        HorizontalDivider()
                    }
                } else {
                    CampusRecordTabs(if (stop) listOf("停一节课","停几天课") else listOf("调一节课","调一天课"),batch,true) { batch=it }
                    if (weeks.isEmpty()) Text("暂无课程") else {
                        if (single && selected != null) {
                            ScheduleChoice("课程",selected.orEmpty(),courses,{ it }) { selected=it }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                            ScheduleChoice(if(range) "开始周次" else "原周次",fromWeek,weeks,::weekText,Modifier.weight(1f)) { fromWeek=it }
                            if (single && course!=null) {
                                if (sessions.size>1) ScheduleChoice("原课次",course,sessions,::sessionText,Modifier.weight(1f)) { chosen=it }
                                else Text(sessionText(course),Modifier.weight(1f))
                            }
                            else ScheduleChoice(if(range) "开始星期" else "原星期",fromDay,daysHere,::weekday,Modifier.weight(1f)) { dayChoice=it }
                        }
                        if (!stop || range) {
                            HorizontalDivider()
                            Text(if(range) "截至" else "调到",style=MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                ScheduleChoice(if(range) "结束周次" else "新周次",newWeek,allWeeks,::weekText,Modifier.weight(1f)) { newWeek=it }
                                ScheduleChoice(if(range) "结束星期" else "新星期",newDay,days,::weekday,Modifier.weight(1f)) { newDay=it }
                            }
                        }
                        if (!stop && single && course!=null) {
                            val starts = times.keys.sorted().filter { start ->
                                start!=course.node && (start until start+course.length).all { it in times }
                            }
                            ScheduleChoice("新节次",node ?: 0,listOf(0)+starts,{
                                if(it==0) "保持原节次" else slot(it,course.length)
                            }) { node=it.takeIf { it>0 } }
                        }
                        Column(Modifier.fillMaxWidth().background(green.copy(alpha=.07f),RoundedCornerShape(12.dp)).padding(12.dp),
                            verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            if (range && target < date) Text("结束时间早于开始时间")
                            else if (rows.isEmpty()) Text("暂无课程")
                            else {
                                if (!stop) {
                                    if (single) Text(rows.first().name,style=MaterialTheme.typography.titleMedium)
                                    val before = if (single) slot(rows.first().node,rows.first().length) else ""
                                    val after = if (single) slot(node ?: rows.first().node,rows.first().length) else ""
                                    Text("原时间   第${fromWeek}周  ${date.caption()}  $before",
                                        style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("新时间   第${newWeek}周  ${target.caption()}  $after",
                                        style=MaterialTheme.typography.titleSmall,color=green)
                                }
                                if (stop || !single) {
                                    Text("共 ${rows.size} 次课",style=MaterialTheme.typography.labelLarge,color=green)
                                    rows.groupBy { term.dateOf(it) }.toSortedMap().forEach { (day,lessons) ->
                                        HorizontalDivider()
                                        if (stop) Text("第${term.week(day)}周  ${day.caption()}",style=MaterialTheme.typography.titleSmall,color=green)
                                        lessons.sortedBy { it.node }.forEach { row ->
                                            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                                Text(slot(row.node,row.length),style=MaterialTheme.typography.bodyMedium)
                                                Text(row.name,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                TextButton(close) { Text(if(mode==Adjustment.History) "完成" else "取消") }
                if (mode!=Adjustment.History) Button({
                    if (draft in term.adjust(rules+draft).conflicts) confirm=true else commit()
                },enabled=valid) { Text("保存调整") }
            }
        }
    }
    if (confirm) CampusGlassAlertDialog({ confirm=false },{ Text("上课时间冲突") },
        { TextButton(::commit) { Text("保存调整") } },
        { TextButton({ confirm=false }) { Text("取消") } },
        { Text("目标节次已有课程，保存后会同时保留。") })
}
