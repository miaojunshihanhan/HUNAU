package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color

/**
 * @brief 根据登录状态显示登录页或校园服务页面
 * @param 无
 * @return 无
 */
@Composable
internal fun CampusApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("virtual_card", 0) }
    var openId by remember { mutableStateOf(prefs.getString("openid", null)) }
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(containerColor = MaterialTheme.colorScheme.surface, bottomBar = {
        if (openId != null) NavigationBar(containerColor = Color.White) {
            listOf("门禁码", "课表").forEachIndexed { index, name ->
                NavigationBarItem(selected = index == tab, onClick = { tab = index },
                    icon = { Text(if (index == 0) "▦" else "▤", fontSize = 24.sp) },
                    label = { Text(name) })
            }
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)) {
            val current = openId
            when {
                current == null -> LoginScreen {
                    prefs.edit().putString("openid", it).apply()
                    openId = it
                }
                tab == 1 -> TimetableScreen()
                else -> PaymentScreen(current, onChangeLink = {
                    prefs.edit().remove("openid").apply()
                    openId = null
                })
            }
        }
    }
}
