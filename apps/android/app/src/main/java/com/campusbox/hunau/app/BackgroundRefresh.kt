package com.campusbox.hunau.app

import android.app.*
import android.content.*
import android.os.Build
import com.campusbox.hunau.feature.homework.HomeworkAlerts
import com.campusbox.hunau.feature.notice.NoticeApi
import com.campusbox.hunau.feature.repair.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val BACKGROUND_REFRESH = "com.campusbox.hunau.BACKGROUND_REFRESH"
private const val REQUEST = 9012
private const val PERIOD = 12L * 60L * 60L * 1000L

internal object CampusNotifications {
    const val NEW_HOMEWORK = "new_homework"
    const val NEW_NOTICE = "new_notice"
    const val REPAIR_PROGRESS = "repair_progress"
    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(NEW_HOMEWORK, "新增作业提醒", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(NEW_NOTICE, "学习通知提醒", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(REPAIR_PROGRESS, "工单进度提醒", NotificationManager.IMPORTANCE_DEFAULT)
        ))
    }
}

internal class BackgroundRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val result = goAsync()
        runBackgroundRefresh(context) { result.finish() }
    }
}

private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ ->
    android.util.Log.w("BackgroundRefresh", "后台检查启动失败")
})
private val refreshLock = Mutex()

// 同步网络请求可能比广播期限更长。超时解除广播等待，取消后不再投递结果。
internal fun runBackgroundRefresh(context: Context, done: () -> Unit = {}) {
    val ctx = context.applicationContext
    backgroundScope.launch {
        val work = backgroundScope.launch {
            refreshLock.withLock { checkServices(ctx) }
        }
        try {
            withTimeoutOrNull(8_000) { work.join() }
        } finally {
            work.cancel()
            runCatching { scheduleBackgroundRefresh(ctx) }
            done()
        }
    }
}

internal suspend fun runChecks(vararg checks: suspend () -> Unit) = coroutineScope {
    checks.forEach { check ->
        launch {
            try { check() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* 各业务独立失败，保留上次成功的基线。 */ }
        }
    }
}

private suspend fun checkServices(ctx: Context) {
    CampusNotifications.ensure(ctx)
    val sessions = SessionStore.get(ctx)
    val snapshot = sessions.snapshot()
    val session = snapshot.session ?: return
    val prefs = ctx.getSharedPreferences("background_alerts_${session.account}", Context.MODE_PRIVATE)
    runChecks(
        { HomeworkAlerts.refresh(ctx, null, true) },
        {
            val notices = NoticeApi(session).list(java.time.Year.now().value, "").rows
            currentCoroutineContext().ensureActive()
            sessions.ifCurrent(snapshot) {
                val oldNotices = prefs.getStringSet("notice_ids", emptySet()).orEmpty()
                val firstNotice = !prefs.contains("notice_initialized")
                if (!firstNotice) notices.filter { it.uuid !in oldNotices }.take(5).forEach { notify(ctx, CampusNotifications.NEW_NOTICE, "学习通知提醒", it.title, it.uuid.hashCode()) }
                prefs.edit().putStringSet("notice_ids", notices.map { it.uuid }.toSet()).putBoolean("notice_initialized", true).apply()
            }
        },
        {
            val api = RepairApi(session, "", session.account)
            val orders = try { api.read { orders(Folder.Active, 1) } } finally { api.close() }
            currentCoroutineContext().ensureActive()
            sessions.ifCurrent(snapshot) {
                val current = orders.associate { it.id to (it.status + "|" + it.raw.toString()) }
                val old = prefs.getStringSet("repair_states", emptySet()).orEmpty().associate { it.substringBefore('|') to it.substringAfter('|') }
                if (prefs.contains("repair_initialized")) current.filter { old[it.key] != it.value }.forEach { (id, state) ->
                    notify(ctx, CampusNotifications.REPAIR_PROGRESS, "工单进度提醒", "工单 ${id.take(12)} 有新的进度", id.hashCode())
                }
                prefs.edit().putStringSet("repair_states", current.map { "${it.key}|${it.value}" }.toSet()).putBoolean("repair_initialized", true).apply()
            }
        }
    )
}

private fun notify(ctx: Context, channel: String, title: String, text: String, id: Int) {
    val manager = ctx.getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled()) return
    manager.notify("background/$channel/$id", id, Notification.Builder(ctx, channel)
        .setSmallIcon(com.campusbox.hunau.R.drawable.ic_service_book).setAutoCancel(true)
        .setContentTitle(title).setContentText(text).setCategory(Notification.CATEGORY_EVENT).build())
}

internal fun scheduleBackgroundRefresh(context: Context) {
    val alarm = context.getSystemService(AlarmManager::class.java)
    val pending = PendingIntent.getBroadcast(context, REQUEST,
        Intent(context, BackgroundRefreshReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val at = System.currentTimeMillis() + PERIOD
    try {
        if (Build.VERSION.SDK_INT >= 31 && alarm.canScheduleExactAlarms())
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    } catch (_: SecurityException) { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
}
