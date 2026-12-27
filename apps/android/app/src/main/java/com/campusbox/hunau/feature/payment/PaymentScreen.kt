package com.campusbox.hunau.feature.payment

import com.campusbox.hunau.ui.CampusGlassButton
import com.campusbox.hunau.ui.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp

@Composable
internal fun PaymentScreen(state: CardState, onRefresh: () -> Unit, bottomClearance: Dp, showBack: Boolean = false, back: () -> Unit = {}) {
    val card = state.card
    val current = card?.bitmap
    val error = state.failed
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)).padding(top = 24.dp, bottom = 24.dp + bottomClearance),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (showBack) Row(Modifier.fillMaxWidth()) { CampusBackButton(back) }
        CampusHeader("门禁码", card?.holder?.name, card?.holder?.studentNumber)
        Box(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f)
            .campusGlass().padding(8.dp).background(Color.White, MaterialTheme.shapes.small).padding(16.dp),
            contentAlignment = Alignment.Center) {
            when {
                current != null -> Image(current.asImageBitmap(), "门禁码", Modifier.fillMaxSize())
                error -> Text("门禁码加载失败", color = Color(0xFF953A32))
                else -> CircularProgressIndicator(color = Color(0xFF154D40))
            }
        }
        if (error) Text("请检查网络后重试。", style = MaterialTheme.typography.bodyMedium)
        if (error) CampusRefreshAction("刷新门禁码", onRefresh)
        else CampusGlassButton("刷新门禁码", onRefresh, Modifier.fillMaxWidth(), enabled = current != null)

    }
}
