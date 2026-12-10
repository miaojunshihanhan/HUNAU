package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.catalog.components.LiquidBottomTab
import com.kyant.backdrop.catalog.components.LiquidBottomTabs

internal val CampusTabsClearance = 100.dp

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
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val backdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop).background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp)) {
            val current = openId
            when {
                current == null -> LoginScreen {
                    prefs.edit().putString("openid", it).apply()
                    openId = it
                }
                else -> {
                    PaymentScreen(current, visible = tab == 0, onChangeLink = {
                    prefs.edit().remove("openid").apply()
                    openId = null
                    })
                    if (tab == 1) TimetableScreen()
                }
            }
        }
        if (openId != null) Box(Modifier.align(Alignment.BottomCenter)) {
            LiquidBottomTabs(
                selectedTabIndex = { tab },
                onTabSelected = { tab = it },
                backdrop = backdrop,
                tabsCount = 2,
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f),
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)
                    .widthIn(max = 360.dp).fillMaxWidth(0.5f)
            ) {
                listOf("门禁码", "课表").forEachIndexed { index, label ->
                    LiquidBottomTab(
                        onClick = { tab = index },
                        modifier = Modifier.semantics { selected = tab == index }
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
