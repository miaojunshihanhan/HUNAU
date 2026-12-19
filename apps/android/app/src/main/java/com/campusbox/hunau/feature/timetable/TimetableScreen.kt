package com.campusbox.hunau.feature.timetable

import com.campusbox.hunau.ui.*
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
    val pager = key(data) {
        rememberPagerState(initialPage = if (data != null && current != null && current in 1..data.weeks) current - 1 else 0) { data?.weeks ?: 1 }
    }
    val scope = rememberCoroutineScope()
    val shown = pager.currentPage + 1
    val inTerm = data != null && current != null && current in 1..data.weeks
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
            if (current != null && data != null) {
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
                                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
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
    if (menu != TimetableMenu.Import && message.isNotEmpty()) Text(message, Modifier.padding(horizontal = 16.dp))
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
            detail = data.occurrences(week,times).find { it.key == link.second }?.lesson
            request.value = null
        }
    }
    key(data) {
        HorizontalPager(state=pager, modifier=Modifier.fillMaxSize(), verticalAlignment=Alignment.Top) { page ->
            TimetableLayout(data, page+1, today, times, bottomClearance) { detail = it }
        }
    }
    detail?.let { c ->
        CampusGlassAlertDialog(onDismissRequest = { detail = null }, title = { Text(c.name) },
            text = { Text(listOf(c.room, c.teacher, "第 ${c.node}–${c.node+c.length-1} 节",
                "${time(c.node, "startTime")}–${time(c.node+c.length-1, "endTime")}",
                "第 ${c.first}–${c.last} 周" + when(c.type) {1 -> "（单周）"; 2 -> "（双周）"; else -> ""})
                .filter { it.isNotBlank() }.joinToString("\n")) },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
}

private enum class TimetableMenu { Import, More }
