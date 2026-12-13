package com.campusbox.hunau

import android.os.Bundle
import com.campusbox.hunau.app.CampusApp
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import com.campusbox.hunau.ui.theme.HUNAUTheme

class MainActivity : ComponentActivity() {
    /**
     * @brief 初始化主活动并加载校园应用界面
     * @param savedInstanceState 系统保存的活动状态，首次创建时可为空
     * @return 无
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentBar = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBar, navigationBarStyle = transparentBar)
        setContent {
            HUNAUTheme { CampusApp() }
        }
    }
}
