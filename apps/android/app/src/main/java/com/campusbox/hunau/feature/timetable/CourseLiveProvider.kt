package com.campusbox.hunau.feature.timetable

import android.app.*
import android.content.Context
import android.os.Build
import com.campusbox.hunau.R
import java.time.*
import kotlinx.coroutines.*
import java.time.format.DateTimeFormatter

internal fun Long.clock() = Instant.ofEpochMilli(this).atZone(campusZone).format(DateTimeFormatter.ofPattern("HH:mm"))

internal object CourseLiveProvider {
    fun status(ctx: Context): String = when {
        Build.VERSION.SDK_INT < 36 -> "使用系统持续通知，Android 16 及以上支持实时通知"
        !ctx.notificationsAllowed() -> "允许通知后可使用课程提醒"
        !ctx.getSystemService(NotificationManager::class.java).canPostPromotedNotifications() ->
            "实时通知未获系统允许，使用持续通知"
        else -> "使用 Android 原生实时通知，展示位置由系统决定"
    }

    fun post(ctx: Context, tag: String, row: CourseOccurrence, now: Long) {
        val id = if (tag == "preview") 1 else tag.hashCode()
        val notice = build(ctx,row,now)
        notice.extras.putString("hunau.course.tag",tag)
        MinuteReminder.post(ctx,tag,id,notice,requireNotNull(row.start))
    }

    internal fun build(ctx: Context, row: CourseOccurrence, now: Long): Notification {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"上课提醒",NotificationManager.IMPORTANCE_DEFAULT))
        val builder = Notification.Builder(ctx,CHANNEL)
            .setSmallIcon(R.drawable.ic_course).setContentTitle(row.lesson.name)
            .setContentText(row.lesson.room.ifBlank { "地点待定" })
            .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(ctx.courseTap(row.week,row.key)).setOnlyAlertOnce(true)
        if (Build.VERSION.SDK_INT >= 36 && manager.canPostPromotedNotifications())
            builder.setOngoing(true).setRequestPromotedOngoing(true)
        return MinuteReminder.format(builder,requireNotNull(row.start),now,now + MinuteReminder.duration).build()
    }
}

internal object MinuteReminder {
    const val duration = 300000L
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun format(builder: Notification.Builder, target: Long, now: Long, expiry: Long): Notification.Builder {
        val minutes = ((target - now + 59999) / 60000).coerceAtLeast(1)
        if (Build.VERSION.SDK_INT >= 36) builder.setShortCriticalText("${minutes}分")
        return builder.setSubText("${minutes}分钟").setShowWhen(false)
            .setTimeoutAfter((minOf(target,expiry) - now).coerceIn(1L,duration))
    }

    fun post(ctx: Context, tag: String, id: Int, notice: Notification, target: Long) {
        val app = ctx.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java)
        val expiry = System.currentTimeMillis() + notice.timeoutAfter
        notice.extras.putLong("hunau.expiry",expiry)
        manager.notify(tag,id,notice)
        // Android owns expiry even when the process is stopped. Never restart a dismissed reminder.
        scope.launch {
            while (true) {
                val remaining = target - System.currentTimeMillis()
                if (remaining <= 0) break
                delay((remaining - 1) % 60000 + 1)
                val now = System.currentTimeMillis()
                if (now >= expiry || now >= target) break
                val current = manager.activeNotifications.firstOrNull { it.tag == tag && it.id == id } ?: break
                if (current.notification.extras.getLong("hunau.expiry") != expiry) break
                val builder = Notification.Builder.recoverBuilder(app,current.notification)
                try {
                    manager.notify(tag,id,format(builder,target,now,expiry).build())
                } catch (_: SecurityException) { break }
            }
        }
    }
}
