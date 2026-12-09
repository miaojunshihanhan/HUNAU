package com.campusbox.hunau

import android.os.Bundle
import android.webkit.*
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import org.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val green = Color(0xff165744)
private val paper = Color(0xfff7f9f5)
private const val loginUrl = "https://sso.hunau.edu.cn/cas/login?service=https%3A%2F%2Fportal.hunau.edu.cn%2Ffusion%2Fcas%2Flogin"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = green, surface = paper)) {
                var tab by rememberSaveable { mutableIntStateOf(0) }
                var portalReady by remember { mutableStateOf(false) }
                Scaffold(containerColor = paper, bottomBar = {
                    if (portalReady || tab == 1) NavigationBar(containerColor = Color.White) {
                        listOf("付款码", "课表").forEachIndexed { index, name ->
                            NavigationBarItem(selected = index == tab, onClick = { tab = index },
                                icon = { Text(if (index == 0) "▦" else "▤", fontSize = 24.sp) },
                                label = { Text(name) })
                        }
                    }
                }) { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 12.dp)) {
                        if (tab == 0) CampusPortal(portalReady, { portalReady = it }, { tab = 1 }) else Timetable()
                    }
                }
            }
        }
    }
}

@Composable
private fun CampusPortal(portalReady: Boolean, onPortalReady: (Boolean) -> Unit, openSchedule: () -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var notice by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(loading, attempt) {
        if (loading) {
            kotlinx.coroutines.delay(15000)
            if (loading) notice = "学校页面响应较慢，可继续等待或点刷新重试。"
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (portalReady) "校园门户" else "校园账号登录", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = { notice = ""; loading = true; attempt++; browser?.let { view ->
            if (view.url.isNullOrBlank() || !portalReady) view.loadUrl(loginUrl) else view.reload()
        } }) { Text("刷新") }
    }
    if (!portalReady) {
        Text("请在学校统一登录页输入学工号和密码。", color = green)
        TextButton(onClick = openSchedule) { Text("查看离线课表") }
    }
    if (loading && notice.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("正在连接学校页面…", Modifier.padding(vertical = 8.dp))
    }
    if (notice.isNotEmpty()) Text(notice, Modifier.padding(vertical = 12.dp))
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    loading = true
                    notice = ""
                }
                override fun onPageCommitVisible(view: WebView, url: String) {
                    loading = false
                    if (notice.startsWith("学校页面响应较慢")) notice = ""
                }
                override fun onPageFinished(view: WebView, url: String) {
                    val page = Uri.parse(url)
                    if (page.scheme == "https" && page.host == "portal.hunau.edu.cn") onPortalReady(true)
                    if (page.host == "sso.hunau.edu.cn") onPortalReady(false)
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return request.url.scheme != "https"
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) {
                        loading = false
                        notice = "学校页面加载失败（${error.errorCode}），请检查网络后刷新。"
                    }
                }
            }
            browser = this
            post { if (isAttachedToWindow) loadUrl(loginUrl) }
        }
    }, onRelease = { it.stopLoading(); it.destroy() })
}

private data class Lesson(val name: String, val room: String, val teacher: String, val day: Int,
    val node: Int, val length: Int, val first: Int, val last: Int, val type: Int)

private data class Term(val name: String, val start: LocalDate, val weeks: Int, val lessons: List<Lesson>)

private fun parseTerm(source: String): Term {
    val lines = source.trim().removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
    val meta = JSONObject(lines[2])
    val names = JSONArray(lines[3])
    val titles = (0 until names.length()).associate {
        val item = names.getJSONObject(it)
        item.getInt("id") to item.getString("courseName")
    }
    val entries = JSONArray(lines[4])
    val weeks = meta.getInt("maxWeek")
    require(weeks in 1..100)
    val lessons = (0 until entries.length()).map {
        val row = entries.getJSONObject(it)
        val lesson = Lesson(titles.getValue(row.getInt("id")), row.optString("room"), row.optString("teacher"),
            row.getInt("day"), row.getInt("startNode"), row.getInt("step"), row.getInt("startWeek"),
            row.getInt("endWeek"), row.optInt("type"))
        require(lesson.day in 1..7 && lesson.node in 1..50 && lesson.length in 1..(51-lesson.node))
        lesson
    }
    return Term(meta.getString("tableName"), LocalDate.parse(meta.getString("startDate"),
        DateTimeFormatter.ofPattern("uuuu-M-d")), weeks, lessons)
}

@Composable
private fun Timetable() {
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("课表", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("导入课表") }
    }
    Text(if (imported.isNullOrEmpty()) "尚未导入课表" else "上次导入  $imported", color = green)
    if (message.isNotEmpty()) Text(message)
    val data = term ?: return
    val today = LocalDate.now()
    val current = (ChronoUnit.DAYS.between(data.start, today).toInt().floorDiv(7) + 1)
    val times = remember { JSONArray(ctx.assets.open("periods.json").bufferedReader().use { it.readText() }) }
    fun time(node: Int, key: String) = times.optJSONObject(node - 1)?.optString(key).orEmpty()
    var detail by remember { mutableStateOf<Lesson?>(null) }
    key(data) {
        val pager = rememberPagerState(initialPage = if (current in 1..data.weeks) current - 1 else 0) { data.weeks }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
            val week = page + 1
            Column(Modifier.fillMaxSize()) {
                Text("${data.name} · 第 ${week} 周", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp))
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
                Row(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    Column(Modifier.width(30.dp)) {
                        for (node in 1..count) Column(Modifier.height(height)) {
                            Text("$node", color = green)
                            Text(time(node, "startTime"), fontSize = 9.sp)
                        }
                    }
                    for (day in 1..7) Box(Modifier.weight(1f).height(height * count)) {
                        lessons.filter { it.day == day }.forEach { lesson ->
                            Column(Modifier.offset(y = height * (lesson.node - 1)).height(height * lesson.length)
                                .fillMaxWidth().padding(1.dp).background(Color(0xffdbece3), RoundedCornerShape(6.dp))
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
        AlertDialog(onDismissRequest = { detail = null }, title = { Text(c.name) },
            text = { Text(listOf(c.room, c.teacher, "第 ${c.node}–${c.node+c.length-1} 节",
                "${time(c.node, "startTime")}–${time(c.node+c.length-1, "endTime")}",
                "第 ${c.first}–${c.last} 周" + when(c.type) {1 -> "（单周）"; 2 -> "（双周）"; else -> ""})
                .filter { it.isNotBlank() }.joinToString("\n")) },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
}



