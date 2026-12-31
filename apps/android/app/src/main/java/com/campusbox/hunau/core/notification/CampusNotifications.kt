package com.campusbox.hunau.core.notification

import android.app.*
import android.content.Context
import android.os.Build
import kotlinx.coroutines.*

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

// 阻塞式网络请求可能超出广播期限。停止等待后取消任务，业务提交前再次检查取消状态。
internal suspend fun Job.awaitBroadcastDeadline(timeoutMillis: Long = 8_000) {
    try {
        withTimeoutOrNull(timeoutMillis) { join() }
    } finally {
        cancel()
    }
}
