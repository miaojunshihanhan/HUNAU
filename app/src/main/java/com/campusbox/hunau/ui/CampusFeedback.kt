package com.campusbox.hunau.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal enum class FeedbackKind(val ink: Color, val symbol: String) {
    Success(Color(0xFF17673C), "✓"), Failure(Color(0xFFAA2525), "!"),
    Pending(Color(0xFF914B00), "…"), Progress(Color(0xFF245580), "")
}

internal data class CampusFeedback(val title: String, val kind: FeedbackKind)

internal class FeedbackState {
    var current by mutableStateOf<CampusFeedback?>(null)
    fun show(title: String, kind: FeedbackKind = FeedbackKind.Success) {
        current = CampusFeedback(title, kind)
    }
}

internal val LocalFeedback = staticCompositionLocalOf { FeedbackState() }

@Composable
internal fun CampusFeedbackHost(state: FeedbackState, modifier: Modifier = Modifier) {
    val event = state.current ?: return
    val duration = if (event.kind == FeedbackKind.Success) 3000 else 4500
    var progress by remember(event) { mutableFloatStateOf(1f) }
    val animatedProgress by animateFloatAsState(progress, tween(duration), label = "提示剩余时间")
    LaunchedEffect(event) {
        progress = 0f
        delay(duration.toLong())
        if (state.current == event) state.current = null
    }
    Surface(modifier.then(Modifier.imePadding()).padding(16.dp).widthIn(max = 460.dp),
        color = Color.White.copy(alpha = .97f), shape = RoundedCornerShape(20.dp), shadowElevation = 5.dp) {
        Column {
            FeedbackRow(event)
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                drawRoundRect(Color(0xFFE4F1E6), cornerRadius = CornerRadius(size.height / 2))
                drawRoundRect(Color(0xFF1AAD19),
                    size = Size(size.width * animatedProgress.coerceIn(0f, 1f), size.height),
                    cornerRadius = CornerRadius(size.height / 2))
            }
        }
    }
}

@Composable
private fun FeedbackRow(event: CampusFeedback) {
    val ink = event.kind.ink
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (event.kind == FeedbackKind.Progress) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Text(event.kind.symbol, color = ink, style = MaterialTheme.typography.titleMedium)
        Text(event.title, color = ink, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun OperationResult(message: String, successLabel: String = message, details: String = "",
                             consume: () -> Unit) {
    if (message.isBlank()) return
    val host = LocalFeedback.current
    val kind = when {
        message.startsWith("正在") -> FeedbackKind.Progress
        listOf("待确认","待核实","核对","暂未","未知","未确认","手动刷新").any { it in message } -> FeedbackKind.Pending
        listOf("成功", "已保存", "已提交", "已重新提交", "已删除", "已更新").any { it in message } -> FeedbackKind.Success
        else -> FeedbackKind.Failure
    }
    val title = if (kind == FeedbackKind.Success) successLabel else message
    LaunchedEffect(message) {
        host.show(title, kind)
        if (kind == FeedbackKind.Success) consume()
    }
    if (kind != FeedbackKind.Success) {
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = kind.ink.copy(alpha = .07f)) {
            FeedbackRow(CampusFeedback(title, kind))
        }
    }
    if (details.isNotBlank()) OperationDetails(details)
}

@Composable
internal fun OperationDetails(details: String) {
    var expanded by remember(details) { mutableStateOf(false) }
    TextButton({ expanded = !expanded }) { Text(if (expanded) "收起详情" else "查看操作详情") }
    if (expanded) Text(details, style = MaterialTheme.typography.bodyMedium)
}
