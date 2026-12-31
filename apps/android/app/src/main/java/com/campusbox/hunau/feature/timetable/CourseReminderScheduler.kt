package com.campusbox.hunau.feature.timetable

import com.campusbox.hunau.core.session.*
import android.app.*
import android.content.*
import androidx.compose.runtime.*
import com.campusbox.hunau.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.*

internal val LocalCourseLink = compositionLocalOf { mutableStateOf<Pair<Int,String>?>(null) }
internal val LocalOwner = compositionLocalOf { "" }
internal fun Context.prefs(owner: String): SharedPreferences {
    val id = java.security.MessageDigest.getInstance("SHA-256").digest(owner.toByteArray())
    return getSharedPreferences("course_" + android.util.Base64.encodeToString(id,
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP),Context.MODE_PRIVATE)
}
internal fun Context.courseIntent(week: Int, key: String = "") =
    Intent(this,MainActivity::class.java).setAction("com.campusbox.hunau.COURSE")
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("week",week).putExtra("key",key)

internal fun Context.courseTap(week: Int, key: String = ""): PendingIntent =
    PendingIntent.getActivity(this,0,courseIntent(week,key).setIdentifier("$week/$key"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

internal const val CHANNEL = "course_alerts"
internal fun Context.notificationsAllowed(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

class CourseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CourseReminderScheduler.refresh(context) { pending.finish() }
    }
}

internal object CourseReminderScheduler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    fun refresh(context: Context, done: () -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            try {
                lock.withLock {
                    val sessions = SessionStore.get(app)
                    val snapshot = sessions.snapshot()
                    val owner = snapshot.session?.account
                    val term = owner?.let { TimetableRepository(app,it).read().term }
                    sessions.ifCurrent(snapshot) { reconcile(app,owner,term) }
                }
            } catch (e: Exception) {
                android.util.Log.e("CourseSchedule","无法刷新课表",e)
            } finally { done() }
        }
    }

    private fun reconcile(ctx: Context, owner: String?, term: Term?) {
        val alarm = ctx.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(ctx,0,Intent(ctx,CourseReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarm.cancel(pending)
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(campusZone).toLocalDate()
        val settings = ctx.prefs(owner.orEmpty())
        val history = settings.getString("historyDate",null)
        if (history != today.toString()) {
            val edit = settings.edit()
            settings.all.keys.filter { it.startsWith("course/") }.forEach { edit.remove(it) }
            edit.putString("historyDate",today.toString()).apply()
        }
        val enabled = owner != null && settings.getBoolean("enabled",false) && ctx.notificationsAllowed()
        val lead = settings.getInt("lead",20)
        val week = term?.week(today) ?: 0
        val times = periods(ctx)
        val rows = term?.occurrences(week,times).orEmpty()
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val live = manager.activeNotifications.filter { it.notification.extras.getString("hunau.course.tag")?.startsWith("course/") == true }
        val keep = mutableSetOf<String>()
        val widgets = CourseWidgets.installed(ctx)
        var next = Long.MAX_VALUE
        fun consider(time: Long) { if (time > now) next = minOf(next,time) }
        if (widgets || enabled) consider(today.plusDays(1).atStartOfDay(campusZone).toInstant().toEpochMilli())
        for (row in rows) {
            val start = row.start ?: continue
            val end = row.end ?: continue
            if (widgets) { consider(start); consider(end) }
            if (!enabled) continue
            val remind = row.remind(lead)!!
            consider(remind)
            consider(start)
            if (now < remind || now >= start) continue
            val tag = "course/${owner.hashCode()}/${row.key}"
            keep.add(tag)
            if (settings.getBoolean(tag,false)) continue
            try {
                CourseLiveProvider.post(ctx,tag,row,now)
            } catch (_: SecurityException) { continue }
            settings.edit().putBoolean(tag,true).apply()
        }
        live.filterNot { it.notification.extras.getString("hunau.course.tag") in keep }.forEach { manager.cancel(it.tag,it.id) }
        if (owner == null) manager.cancel("preview",1)
        if (next != Long.MAX_VALUE) {
            try {
                if (enabled && alarm.canScheduleExactAlarms()) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pending)
                else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pending)
            } catch (_: SecurityException) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pending)
            }
        }
        if (widgets) CourseWidgets.render(ctx,owner,term,week,today,rows,now)
    }
}
