package com.campusbox.hunau.feature.homework

import com.campusbox.hunau.core.session.*
import android.content.*
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.campusbox.hunau.R
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.campusbox.hunau.feature.timetable.prefs
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
private fun HomeworkSettings(prefs: SharedPreferences, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val manager = ctx.getSystemService(android.app.NotificationManager::class.java)
    var allowed by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    fun update() {
        allowed = manager.areNotificationsEnabled()
        HomeworkAlerts.run(ctx,true)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { update() }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { update() }
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName)
    CampusGlassAlertDialog(dismiss, title = { Text("作业截止提醒") },
        confirmButton = { Button(onClick = dismiss) { Text("完成") } }, text = {
            HomeworkSwitches(prefs) {
                if (!allowed && android.os.Build.VERSION.SDK_INT >= 33)
                    permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            if (!allowed) Text("请允许通知以接收作业截止提醒。")
            TextButton({ system.launch(notifications) }) { Text("通知设置") }
            if (!ctx.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()) {
                TextButton({
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${ctx.packageName}"))
                    system.launch(if (intent.resolveActivity(ctx.packageManager) != null) intent else Intent(Settings.ACTION_SETTINGS))
                }) { Text("允许准时提醒") }
            }
            if (android.os.Build.VERSION.SDK_INT >= 36 && allowed) {
                TextButton({
                    try {
                        system.launch(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName))
                    } catch (_: ActivityNotFoundException) { system.launch(notifications) }
                }) { Text("实时通知设置") }
            }
        })
}

@Composable
private fun HomeworkSwitches(prefs: SharedPreferences, request: () -> Unit) {
    val ctx = LocalContext.current
    var values by remember(prefs) { mutableStateOf(homeworkOptions.keys.associateWith { prefs.getBoolean(it,true) }) }
    homeworkOptions.forEach { (key,label) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label,Modifier.weight(1f))
            Switch(values.getValue(key),{ checked ->
                prefs.edit().putBoolean(key,checked).apply()
                values = values + (key to checked)
                HomeworkAlerts.run(ctx,true)
                if (checked) request()
            },enabled = key == "hw" || values.getValue("hw"))
        }
    }
}

private val clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private fun Homework.deadline() = due?.let { clock.format(Instant.ofEpochMilli(it)) } ?: "暂未提供"
private fun Homework.remaining(now: Long): String {
    if (status(now) != Submission.Pending) return status(now).label
    val minutes = due?.let { (it - now + 59999) / 60000 } ?: return raw.ifBlank { "剩余时间未知" }
    return "剩余" + (if (minutes >= 60) "${minutes / 60} 小时 " else "") + "${minutes % 60} 分钟"
}
@Composable
private fun Homework.tint(now: Long) = when (window(now)) {
    24 -> MaterialTheme.colorScheme.error
    48 -> Color(0xFFAC5000)
    else -> MaterialTheme.colorScheme.onSurface
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeworkScreen(account: CampusSession, lifecycle: Lifecycle, secondary: Boolean, clearance: Dp,
    detail: String?, select: (String?) -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember(account) { ctx.prefs(account.account) }
    val scope = rememberCoroutineScope()
    var rows by remember(account) { mutableStateOf(prefs.homework()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15000)
        }
    }
    fun refresh() {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                rows = HomeworkAlerts.refresh(ctx.applicationContext,account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = (if (e is CampusException) e.reason else "作业同步失败，请检查网络") +
                    if (rows.isEmpty()) "" else "，当前显示缓存"
            } finally { busy = false; now = System.currentTimeMillis() }
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _,event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (settings) HomeworkSettings(prefs) { settings = false }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            if (detail != null || secondary) CampusBackButton { if (detail != null) select(null) else back() }
            if (detail != null) Text("作业详情",style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            CampusRefreshAction(if (detail == null) "刷新作业列表" else "刷新作业详情", ::refresh, !busy)
            if (detail == null) CampusGlassButton("提醒设置", { settings = true }, compact = true)
        }
        val failures = com.campusbox.hunau.ui.LocalFeedback.current
        LaunchedEffect(message) {
            if (message.isNotBlank()) failures.show(message,com.campusbox.hunau.ui.FeedbackKind.Failure)
        }
        if (detail != null) {
            val row = rows.find { it.id == detail }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (row == null) {
                if (!busy) Text("暂时找不到这项作业")
            } else HomeworkDetails(row,now) {
                if (!openStudyApp(ctx, row.url)) message = "无法打开学习通，请检查是否已安装并启用"
            }
        } else PullToRefreshBox(busy,::refresh,Modifier.fillMaxSize()) {
            val visible = rows.filter { it.status(now).ordinal == tab }.sortedBy { it.due ?: Long.MAX_VALUE }
            LazyColumn(Modifier.fillMaxSize(),verticalArrangement = recordSpacing(visible.isEmpty() && !busy && message.isBlank(), 16.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = clearance + 16.dp + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding())) {
                item { CampusHeader("课程作业") }
                item { CampusRecordTabs(Submission.entries.map { it.label },tab,!busy) { tab = it } }
                if (visible.isEmpty() && !busy && message.isBlank()) item { RecordEmpty(R.drawable.ic_service_book, "暂无作业") }
                items(visible,key = { it.id }) { row ->
                    Column(Modifier.fillMaxWidth().campusGlass().clickable { select(row.id) }.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.title,style = MaterialTheme.typography.titleMedium)
                        Text(row.course,style = MaterialTheme.typography.bodyLarge)
                        CampusStatusText(row.remaining(now),row.tint(now))
                        if (row.due != null) Text("预计截止  " + row.deadline(),style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeworkDetails(row: Homework, now: Long, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(row.title,style = MaterialTheme.typography.titleLarge)
        CampusStatusText(row.status(now).label,row.tint(now))
        CampusSection("课程信息") {
            CampusInfoRow("所属课程",row.course.ifBlank { "暂未提供" })
        }
        CampusSection("时间信息") {
            CampusInfoRow("预计截止",row.deadline())
            if (row.status(now) == Submission.Pending) CampusInfoRow("剩余时间",row.remaining(now).removePrefix("剩余"),row.tint(now))
        }
        if (row.url.isNotBlank()) CampusOutlinedButton(open, Modifier.fillMaxWidth()) { Text("前往学习通") }
        else Text("请在学习通中查看该作业")
    }
}

// 限定学习通处理链接，旧客户端不支持页面链接时仅启动应用。
internal fun openStudyApp(context: android.content.Context, url: String?): Boolean {
    val pkg = "com.chaoxing.mobile"
    if (!url.isNullOrBlank()) {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg)
        if (runCatching { context.startActivity(link) }.isSuccess) return true
    }
    val launch = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
    return runCatching { context.startActivity(launch) }.isSuccess
}
