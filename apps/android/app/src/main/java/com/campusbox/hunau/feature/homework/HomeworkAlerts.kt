package com.campusbox.hunau.feature.homework

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.notification.*
import android.app.*
import android.content.*
import android.os.Build
import androidx.compose.runtime.*
import com.campusbox.hunau.MainActivity
import com.campusbox.hunau.R
import com.campusbox.hunau.feature.timetable.prefs
import com.campusbox.hunau.feature.timetable.MinuteReminder
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray

internal val LocalHomeworkLink = compositionLocalOf { mutableStateOf<String?>(null) }
internal const val HOMEWORK = "com.campusbox.hunau.HOMEWORK"
private const val ALERT = "homework_alert"
private const val LIVE = "homework_live"
internal val homeworkOptions = linkedMapOf("hw" to "课程作业提醒", "hw48" to "提前 48 小时",
    "hw24" to "提前 24 小时", "hwLive" to "作业实时更新")

internal fun SharedPreferences.homework(): List<Homework> = runCatching {
    val data = JSONArray(getString("hwCache","[]"))
    List(data.length()) { i ->
        val row = data.getJSONArray(i)
        Homework(row.getString(0),row.getString(1),row.getString(2),Submission.valueOf(row.getString(3)),
            row.optLong(4).takeIf { it > 0 },row.getString(5),row.getString(6))
    }
}.getOrDefault(emptyList())

class HomeworkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        HomeworkAlerts.run(context, true) { result.finish() }
    }
}

internal object HomeworkAlerts {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mutex = Mutex()
    fun run(context: Context, sync: Boolean = false, done: () -> Unit = {}) {
        val ctx = context.applicationContext
        val work = scope.launch {
            try { refresh(ctx,null,sync) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { android.util.Log.w("Homework","后台作业同步失败") }
        }
        scope.launch {
            try { work.awaitBroadcastDeadline() } finally { done() }
        }
    }

    suspend fun refresh(ctx: Context, session: CampusSession?, sync: Boolean = true) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val sessions = SessionStore.get(ctx)
            val snapshot = sessions.snapshot()
            val current = snapshot.session
            if (session != null && current !== session) throw SessionExpired()
            val owner = current?.account
            val prefs = ctx.prefs(owner.orEmpty())
            val old = prefs.homework()
            var added = emptyList<Homework>()
            val now = System.currentTimeMillis()
            val enabled = owner != null && prefs.getBoolean("hw",true)
            val last = prefs.getLong("hwSync",0)
            val needsSync = enabled && (last > now || now - last >= HOUR)
            val result = runCatching {
                if (session == null && !(sync && needsSync)) old
                else {
                    val previous = old.associateBy { it.id }
                    val fresh = fetchHomework(session ?: requireNotNull(current)).map { it.stabilize(previous[it.id]) }
                    // Do not notify on the first ever sync. Subsequent syncs notify only newly seen IDs.
                    added = if (old.isEmpty() && prefs.getLong("hwSync", 0) == 0L) emptyList()
                        else fresh.filter { it.id !in previous }
                    val data = JSONArray()
                    fresh.forEach { row ->
                        data.put(JSONArray().put(row.id).put(row.course).put(row.title).put(row.state.name)
                            .put(row.due ?: 0L).put(row.raw).put(row.url))
                    }
                    currentCoroutineContext().ensureActive()
                    sessions.ifCurrent(snapshot) {
                        prefs.edit().putString("hwCache",data.toString()).putLong("hwSync",now).apply()
                    }
                    fresh
                }
            }
            currentCoroutineContext().ensureActive()
            if (sessions.snapshot() != snapshot) throw SessionExpired()
            val rows = result.getOrDefault(old)
            val nextSync = if (needsSync && sync) now + HOUR else
                (prefs.getLong("hwSync",0) + HOUR).coerceIn(now + 1000,now + HOUR)
            sessions.ifCurrent(snapshot) {
                reconcile(ctx,prefs,if (enabled) rows else emptyList(),if (enabled) nextSync else null)
                if (enabled && added.isNotEmpty()) notifyNew(ctx, added)
            }
            result.getOrThrow()
        }
    }

    private fun notifyNew(ctx: Context, rows: List<Homework>) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        CampusNotifications.ensure(ctx)
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CampusNotifications.NEW_HOMEWORK)?.importance == NotificationManager.IMPORTANCE_NONE) return
        rows.take(5).forEach { row ->
            val intent = Intent(ctx, MainActivity::class.java).setAction(HOMEWORK).putExtra("homework", row.id)
            val tap = PendingIntent.getActivity(ctx, row.id.hashCode(), intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify("new/${row.id}", 2, Notification.Builder(ctx, CampusNotifications.NEW_HOMEWORK)
                .setSmallIcon(R.drawable.ic_service_book).setContentIntent(tap).setAutoCancel(true)
                .setContentTitle("新作业").setContentText(row.course + " " + row.title)
                .setCategory(Notification.CATEGORY_EVENT).build())
        }
    }

    internal fun reconcile(ctx: Context, prefs: SharedPreferences, rows: List<Homework>, nextSync: Long?) {
        val now = System.currentTimeMillis()
        val alarm = ctx.getSystemService(AlarmManager::class.java)
        val alarmTap = PendingIntent.getBroadcast(ctx,0,Intent(ctx,HomeworkReceiver::class.java),PendingIntent.FLAG_IMMUTABLE)
        val pending = rows.filter { it.status(now) == Submission.Pending && it.due != null }.sortedBy { it.due }
        val next = pending.flatMap { row -> listOf(48,24,0).map { row.due!! - it * HOUR } }
            .filter { it > now }.plus(listOfNotNull(nextSync)).minOrNull()
        if (next == null) alarm.cancel(alarmTap)
        else try {
            if (alarm.canScheduleExactAlarms() && next != nextSync)
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,alarmTap)
            else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,alarmTap)
        } catch (_: SecurityException) { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,alarmTap) }

        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(ALERT,"作业截止提醒",NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel(LIVE,"作业实时提醒",NotificationManager.IMPORTANCE_LOW))
        val keep = mutableSetOf<String>()
        val heard = mutableSetOf<String>()
        val edit = prefs.edit()
        val urgent = pending.filter { it.window(now) != null }
        val active = manager.activeNotifications.filter { it.tag?.startsWith("hw/") == true }
        var candidate: Homework? = null
        for (row in urgent) {
            val hours = row.window(now)!!
            val tag = "hw/${row.id}/${row.due}/$hours"
            heard.add(tag)
            if (!manager.areNotificationsEnabled() || !prefs.getBoolean("hw$hours",true) ||
                manager.getNotificationChannel(ALERT).importance == NotificationManager.IMPORTANCE_NONE) continue
            keep.add(tag)
            if (!prefs.getBoolean(tag,false)) {
                try {
                    manager.notify(tag,1,notification(ctx,row,now,hours,false))
                    edit.putBoolean(tag,true)
                    if (candidate == null) candidate = row
                } catch (_: SecurityException) { }
            }
        }
        if (nextSync != null) prefs.all.keys.filter { it.startsWith("hw/") && it !in heard }.forEach { edit.remove(it) }
        edit.apply()
        if (prefs.getBoolean("hwLive",true) && Build.VERSION.SDK_INT >= 36 &&
            manager.areNotificationsEnabled() && manager.canPostPromotedNotifications()) {
            val previous = active.find { it.tag == "hw/live" }?.notification?.extras
            val previousKey = previous?.getString("hunau.alert")
            val first = candidate
            if (previous != null && previousKey in keep && previous.getLong("hunau.expiry") > now &&
                previous.getLong("hunau.due") <= (first?.due ?: Long.MAX_VALUE)) {
                keep.add("hw/live")
            } else if (first != null) {
                val hours = first.window(now)!!
                val live = notification(ctx,first,now,hours,true)
                live.extras.putString("hunau.alert","hw/${first.id}/${first.due}/$hours")
                live.extras.putLong("hunau.due",requireNotNull(first.due))
                try {
                    manager.notify("hw/live",1,live)
                    keep.add("hw/live")
                } catch (_: SecurityException) { }
            }
        }
        active.filter { it.tag !in keep }.forEach { manager.cancel(it.tag,it.id) }
    }

    internal fun notification(ctx: Context, row: Homework, now: Long, hours: Int, live: Boolean): Notification {
        val intent = Intent(ctx,MainActivity::class.java).setAction(HOMEWORK).setIdentifier(row.id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("homework",row.id)
        val tap = PendingIntent.getActivity(ctx,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val due = requireNotNull(row.due)
        // Some Android skins use the title instead of the critical text in the compact chip.
        val compact = "作业即将截止"
        val builder = Notification.Builder(ctx,if (live) LIVE else ALERT)
            .setSmallIcon(R.drawable.ic_service_book).setContentIntent(tap)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_REMINDER)
            .setTimeoutAfter((due - now).coerceAtLeast(1))
            .setContentTitle(if (live) compact else "作业将在 $hours 小时内截止")
            .setContentText(row.course + " " + row.title)
        if (live && Build.VERSION.SDK_INT >= 36) {
            builder.setOngoing(true).setOnlyAlertOnce(true).setRequestPromotedOngoing(true)
                .setShortCriticalText(compact)
                .setStyle(Notification.BigTextStyle()
                    .setBigContentTitle("作业将在 ${hours} 小时后截止")
                    .bigText(row.course + " " + row.title))
            val timeout = (due - now).coerceIn(1L, MinuteReminder.duration)
            builder.setTimeoutAfter(timeout)
            builder.extras.putLong("hunau.expiry", now + timeout)
        } else builder.setAutoCancel(true)
        return builder.build()
    }
}
