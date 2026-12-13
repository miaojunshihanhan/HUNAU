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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import java.time.temporal.ChronoUnit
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
    val today = LocalDate.now()
    val data = state.term
    val current = data?.let { ChronoUnit.DAYS.between(it.start, today).toInt().floorDiv(7) + 1 }
    val pager = key(data) {
        rememberPagerState(initialPage = if (data != null && current != null && current in 1..data.weeks) current - 1 else 0) { data?.weeks ?: 1 }
    }
    val scope = rememberCoroutineScope()
    val shown = pager.currentPage + 1
    val inTerm = data != null && current != null && current in 1..data.weeks
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(interactionSource = null, indication = null, enabled = inTerm, onClickLabel = "回到当前周") {
            current?.let { scope.launch { pager.animateScrollToPage(it - 1) } }
        }) {
            Text("${today.year}/${today.monthValue}/${today.dayOfMonth}", style = MaterialTheme.typography.headlineSmall, color = ink)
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
                            drawLine(ink, point(x, y), point(endX, endY), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                        line(12, 3, 12, 15)
                        line(7, 10, 12, 15)
                        line(12, 15, 17, 10)
                        line(5, 20, 19, 20)
                    }
                }
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)
                    .clickable(interactionSource = null, indication = null, role = Role.Button) { menu = TimetableMenu.More }
                    .semantics { contentDescription = "更多选项" }) {
                    Canvas(Modifier.size(24.dp)) {
                        for (y in listOf(5f, 12f, 19f)) drawCircle(ink, 2.dp.toPx(), Offset(size.width / 2, size.height * y / 24f))
                    }
                }
            }
            if (menu != null) {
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
                                Spacer(Modifier.height(48.dp))
                            } else {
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
    val times = remember { JSONArray(ctx.assets.open("periods.json").bufferedReader().use { it.readText() }) }
    /**
     * @brief 读取指定节次的上课或下课时间
     * @param node 从 1 开始的节次
     * @param key 时间字段名，如 startTime 或 endTime
     * @return 对应的时间字符串，节次或字段缺失时返回空字符串
     */
    fun time(node: Int, key: String) = times.optJSONObject(node - 1)?.optString(key).orEmpty()
    var detail by remember { mutableStateOf<Lesson?>(null) }
    key(data) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
            val week = page + 1
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                val lessons = data.lessons.filter { week in it.first..it.last && (it.type == 0 || it.type == if (week % 2 == 1) 1 else 2) }
                val count = maxOf(10, lessons.maxOfOrNull { it.node + it.length - 1 } ?: 0)
                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                val timeWidth = 38.dp * scale
                Row {
                    Spacer(Modifier.width(timeWidth))
                    "一二三四五六日".forEachIndexed { i, c ->
                        val date = data.start.plusWeeks((week-1).toLong()).plusDays(i.toLong())
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("周$c", color = if (date == today) green else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${date.monthValue}/${date.dayOfMonth}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                val height = 76.dp * scale
                Row(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 8.dp + bottomClearance)) {
                    Column(Modifier.width(timeWidth)) {
                        for (node in 1..count) Column(Modifier.height(height)) {
                            Text("$node", color = green)
                            Text(time(node, "startTime"), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    for (day in 1..7) Box(Modifier.weight(1f).height(height * count)) {
                        lessons.filter { it.day == day }.forEach { lesson ->
                            Column(Modifier.offset(y = height * (lesson.node - 1)).height(height * lesson.length)
                                .fillMaxWidth().padding(1.dp).campusGlass(6.dp)
                                .clickable(interactionSource = null, indication = null) { detail = lesson }.padding(3.dp)) {
                                Text(lesson.name, style = MaterialTheme.typography.bodySmall, maxLines = if (lesson.length == 1) 2 else 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(lesson.room, maxLines = if (lesson.length == 1) 1 else 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = green)
                            }
                        }
                    }
                }
            }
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
