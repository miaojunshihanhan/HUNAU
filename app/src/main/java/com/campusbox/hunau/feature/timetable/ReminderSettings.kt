package com.campusbox.hunau.feature.timetable

import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.ui.*
import java.time.LocalDate

@Composable
internal fun ReminderSettings(show: Boolean, dismiss: () -> Unit) {
    if (!show) return
    val ctx = LocalContext.current
    val owner = LocalOwner.current
    val prefs = remember(owner) { ctx.prefs(owner) }
    val alarm = ctx.getSystemService(AlarmManager::class.java)
    var allowed by remember { mutableStateOf(ctx.notificationsAllowed()) }
    var exact by remember { mutableStateOf(alarm.canScheduleExactAlarms()) }
    var live by remember { mutableStateOf(ctx.canUseLiveCourseNotifications()) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled",false)) }
    var lead by remember { mutableIntStateOf(prefs.getInt("lead",20)) }
    var minutes by remember { mutableStateOf(lead.toString()) }
    val valid = minutes.toIntOrNull()?.takeIf { it in 5..60 }
    fun update() {
        allowed = ctx.notificationsAllowed()
        live = ctx.canUseLiveCourseNotifications()
        exact = alarm.canScheduleExactAlarms()
        prefs.edit().putBoolean("enabled",enabled).putInt("lead",lead).apply()
        CourseReminderScheduler.refresh(ctx)
    }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { update() }
    fun requestExact() {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${ctx.packageName}"))
        if (intent.resolveActivity(ctx.packageManager) != null) system.launch(intent)
        else system.launch(Intent(Settings.ACTION_SETTINGS))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        update()
        if (allowed && !exact && enabled) requestExact()
    }
    CampusGlassAlertDialog(dismiss, title={ Text("上课提醒") },
        confirmButton={ Button(onClick = { lead = requireNotNull(valid); update(); dismiss() }, enabled = valid != null) { Text("保存") } }, text={
            Text("提醒时间",style=MaterialTheme.typography.titleMedium)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("课前提醒",Modifier.weight(1f))
                Switch(enabled,{
                    enabled=it
                    update()
                    if (it && !allowed && Build.VERSION.SDK_INT >= 33)
                        permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    else if (it && allowed && !exact) requestExact()
                })
            }
            OutlinedTextField(minutes, { if (it.length <= 2 && it.all { c -> c in '0'..'9' }) minutes = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("上课前多久通知") }, suffix = { Text("分钟") },
                supportingText = { Text(if (valid == null) "请输入 5 到 60 之间的整数" else "可设置 5–60 分钟") },
                isError = valid == null,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
            Text("上课提醒显示 5 分钟，倒计时以分钟为单位。")
            HorizontalDivider(Modifier.padding(vertical=12.dp))
            Text("通知与权限",style=MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            PermissionRow("课程通知", if (allowed) "已开启" else "未开启",
                if (allowed) "可以接收课前提醒。" else "允许通知后才能收到课前提醒。",
                if (allowed) null else "打开通知设置") {
                system.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName))
            }
            PermissionRow("准时提醒", if (exact) "已开启" else "可能延迟",
                if (exact) "已允许按设定时间提醒。" else "允许精确闹钟可减少后台提醒延迟。",
                if (exact) null else "允许准时提醒", ::requestExact)
            PermissionRow("实时通知", when {
                Build.VERSION.SDK_INT < 36 -> "系统不支持"
                live && allowed -> "可用"
                else -> "未开启"
            }, if (Build.VERSION.SDK_INT < 36) "Android 16 起支持，当前使用普通通知。"
                else "可显示课程倒计时，展示位置由系统决定。",
                if (allowed && Build.VERSION.SDK_INT >= 36) "实时通知设置" else null) {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName)
                try { system.launch(intent) }
                catch (_: android.content.ActivityNotFoundException) {
                    system.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName))
                }
            }
            Spacer(Modifier.height(4.dp))
            TextButton(enabled=allowed,onClick={
                val now = System.currentTimeMillis()
                val sample = Lesson("测试课程","教学楼 101","",1,1,1,1,1,0)
                CourseLiveProvider.post(ctx,"preview",CourseOccurrence(sample,0,LocalDate.now(campusZone),
                    now+10*60000L,now+60*60000L),now)
            }) { Text("课程提醒测试") }
        })
}

private fun android.content.Context.canUseLiveCourseNotifications() =
    Build.VERSION.SDK_INT >= 36 && getSystemService(android.app.NotificationManager::class.java).canPostPromotedNotifications()

@Composable
private fun PermissionRow(title: String, state: String, detail: String, action: String?, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = MaterialTheme.shapes.medium,
        color = colors.primary.copy(alpha = .07f)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(state, style = MaterialTheme.typography.labelMedium,
                    color = if (state == "已开启" || state == "可用") colors.primary else colors.onSurfaceVariant)
            }
            Text(detail, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            if (action != null) TextButton(open) { Text(action) }
        }
    }
}
