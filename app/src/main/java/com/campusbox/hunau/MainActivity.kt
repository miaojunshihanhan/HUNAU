package com.campusbox.hunau

import android.os.Bundle
import com.campusbox.hunau.app.CampusApp
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import com.campusbox.hunau.ui.theme.HUNAUTheme

class MainActivity : ComponentActivity() {
    private val courseLink = androidx.compose.runtime.mutableStateOf<Pair<Int,String>?>(null)
    private val homeworkLink = androidx.compose.runtime.mutableStateOf<String?>(null)
    private fun readCourse(intent: android.content.Intent) {
        if (intent.action == com.campusbox.hunau.feature.homework.HOMEWORK) {
            homeworkLink.value = intent.getStringExtra("homework")
            intent.action = null
        }
        if (intent.action == "com.campusbox.hunau.COURSE") {
            courseLink.value = intent.getIntExtra("week",0) to intent.getStringExtra("key").orEmpty()
            intent.action = null
        }
    }
    override fun onRestart() {
        super.onRestart()
        com.campusbox.hunau.feature.timetable.CourseReminderScheduler.refresh(this)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        readCourse(intent)
    }
    /**
     * @brief 初始化主活动并加载校园应用界面
     * @param savedInstanceState 系统保存的活动状态，首次创建时可为空
     * @return 无
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentBar = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBar, navigationBarStyle = transparentBar)
        readCourse(intent)
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                com.campusbox.hunau.feature.timetable.LocalCourseLink provides courseLink,
                com.campusbox.hunau.feature.homework.LocalHomeworkLink provides homeworkLink
            ) { HUNAUTheme { CampusApp() } }
        }
    }
}
