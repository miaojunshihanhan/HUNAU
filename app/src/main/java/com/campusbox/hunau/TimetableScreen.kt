package com.campusbox.hunau

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import org.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * @brief 显示课程安排并提供课表导入入口
 * @param 无
 * @return 无
 */
@Composable
internal fun TimetableScreen() {
    val green = MaterialTheme.colorScheme.primary
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("schedule", 0) }
    var term by remember { mutableStateOf(prefs.getString("data", null)?.let { runCatching { parseTerm(it) }.getOrNull() }) }
    var message by remember { mutableStateOf("") }
    var imported by remember { mutableStateOf(prefs.getString("imported", "")) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) runCatching {
            val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readNBytes(2_000_001) }
            require(bytes.size <= 2_000_000)
            val raw = bytes.toString(Charsets.UTF_8)
            val parsed = parseTerm(raw)
            val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            prefs.edit().putString("data", raw).putString("imported", now).apply()
            term = parsed
            imported = now
            message = ""
        }.onFailure { message = "无法读取此文件，请选择 WakeUp 导出的 .wakeup_schedule 文件。" }
    }
    val today = LocalDate.now()
    val data = term
    val current = data?.let { ChronoUnit.DAYS.between(it.start, today).toInt().floorDiv(7) + 1 }
    val dateLabel = "${today.monthValue}月${today.dayOfMonth}日"
    val weekLabel = when {
        current == null || data == null -> null
        current < 1 -> "学期未开始"
        current > data.weeks -> "学期已结束"
        else -> "第 ${current} 周"
    }
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(listOfNotNull(dateLabel, weekLabel).joinToString(" · "), Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium, color = green)
        TextButton(onClick = { pick.launch(arrayOf("*/*")) },
            modifier = Modifier.campusGlass(24.dp)) { Text("导入课表") }
    }
    Text(if (imported.isNullOrEmpty()) "尚未导入课表" else "上次导入  $imported", color = green)
    if (message.isNotEmpty()) Text(message)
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
        val pager = rememberPagerState(initialPage = if (current in 1..data.weeks) current - 1 else 0) { data.weeks }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
            val week = page + 1
            Column(Modifier.fillMaxSize()) {
                Text("${data.name} · 第 ${week} 周", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp))
                val lessons = data.lessons.filter { week in it.first..it.last && (it.type == 0 || it.type == if (week % 2 == 1) 1 else 2) }
                val count = maxOf(10, lessons.maxOfOrNull { it.node + it.length - 1 } ?: 0)
                Row {
                    Spacer(Modifier.width(30.dp))
                    "一二三四五六日".forEachIndexed { i, c ->
                        val date = data.start.plusWeeks((week-1).toLong()).plusDays(i.toLong())
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("周$c", color = if (date == today) green else Color.DarkGray)
                            Text("${date.monthValue}/${date.dayOfMonth}", fontSize = 11.sp)
                        }
                    }
                }
                val height = 58.dp
                Row(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = CampusTabsClearance + 8.dp)) {
                    Column(Modifier.width(30.dp)) {
                        for (node in 1..count) Column(Modifier.height(height)) {
                            Text("$node", color = green)
                            Text(time(node, "startTime"), fontSize = 9.sp)
                        }
                    }
                    for (day in 1..7) Box(Modifier.weight(1f).height(height * count)) {
                        lessons.filter { it.day == day }.forEach { lesson ->
                            Column(Modifier.offset(y = height * (lesson.node - 1)).height(height * lesson.length)
                                .fillMaxWidth().padding(1.dp).campusGlass(6.dp)
                                .clickable { detail = lesson }.padding(3.dp)) {
                                Text(lesson.name, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 4)
                                Text(lesson.room, fontSize = 10.sp, lineHeight = 13.sp, color = green)
                            }
                        }
                    }
                }
            }
        }
    }
    detail?.let { c ->
        AlertDialog(modifier = Modifier.campusGlass(28.dp), containerColor = Color.Transparent, onDismissRequest = { detail = null }, title = { Text(c.name) },
            text = { Text(listOf(c.room, c.teacher, "第 ${c.node}–${c.node+c.length-1} 节",
                "${time(c.node, "startTime")}–${time(c.node+c.length-1, "endTime")}",
                "第 ${c.first}–${c.last} 周" + when(c.type) {1 -> "（单周）"; 2 -> "（双周）"; else -> ""})
                .filter { it.isNotBlank() }.joinToString("\n")) },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
}
