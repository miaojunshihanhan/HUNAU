package com.campusbox.hunau.feature.timetable

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.campusbox.hunau.ui.CampusGlassAlertDialog

@Composable
internal fun AddCourseWidgetDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val manager = AppWidgetManager.getInstance(context)
    val supported = manager.isRequestPinAppWidgetSupported
    var failed by remember { mutableStateOf(false) }
    fun installed(provider: Class<*>) = manager.getAppWidgetIds(ComponentName(context, provider)).isNotEmpty()
    fun pin(provider: Class<*>) {
        if (installed(provider)) return
        val requested = try {
            manager.requestPinAppWidget(ComponentName(context, provider), null, null)
        } catch (_: IllegalStateException) {
            false
        }
        if (requested) dismiss() else failed = true
    }
    CampusGlassAlertDialog(dismiss, title = { Text("添加桌面卡片") },
        confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } },
        text = {
            Text("选择要放在主屏幕上的课表。",style=MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(14.dp))
            WidgetOption("今日课程","4 × 2","查看今天的上课时间、教室和教师。",supported,installed(TodayCourseWidget::class.java)) {
                pin(TodayCourseWidget::class.java)
            }
            Spacer(Modifier.height(10.dp))
            WidgetOption("本周课程","4 × 4","查看周一至周日的课程安排和上课地点。",supported,installed(WeekCourseWidget::class.java)) {
                pin(WeekCourseWidget::class.java)
            }
            if (!supported || failed) Text("请长按桌面，在小组件列表里选择 HUNAU 的今日课程或本周课程。")
        })
}

@Composable
private fun WidgetOption(title: String, size: String, detail: String, supported: Boolean, installed: Boolean, add: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = .08f))) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title,style=MaterialTheme.typography.titleMedium)
                Text(size,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
            }
            Text(detail,Modifier.padding(top=4.dp),style=MaterialTheme.typography.bodyMedium)
            if (supported) TextButton(onClick = add, enabled = !installed) { Text(if (installed) "已添加" else "添加$title") }
        }
    }
}
