package com.campusbox.hunau

import android.os.Bundle
import com.campusbox.hunau.app.CampusApp
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

private val green = Color(0xff165744)
private val paper = Color(0xfff7f9f5)
class MainActivity : ComponentActivity() {
    /**
     * @brief 初始化主活动并加载校园应用界面
     * @param savedInstanceState 系统保存的活动状态，首次创建时可为空
     * @return 无
     */
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentBar = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBar, navigationBarStyle = transparentBar)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = green, surface = paper)) {
                CompositionLocalProvider(LocalRippleConfiguration provides RippleConfiguration(color = green)) {
                    CampusApp()
                }
            }
        }
    }
}
