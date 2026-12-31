package com.campusbox.hunau.feature.profile

import com.campusbox.hunau.navigation.Destination
import com.campusbox.hunau.feature.update.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import com.campusbox.hunau.R
import com.campusbox.hunau.core.session.CardHolder
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
@Composable
internal fun Profile(model: Updates, clearance: Dp, holder: CardHolder, logout: () -> Unit,
                     onOpen: (Destination) -> Unit, shortcuts: List<Destination>,
                     onSave: (List<Destination>) -> Unit) {
    val handler = LocalUriHandler.current
    val feedback = LocalFeedback.current
    LaunchedEffect(model.message) {
        val message = model.message
        if (message.isNotEmpty()) {
            val kind = if (message.contains("最新") || message.contains("暂无稳定版本")) FeedbackKind.Success else FeedbackKind.Failure
            feedback.show(message, kind)
            model.consumeMessage()
        }
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var openError by remember { mutableStateOf(false) }
    val transition = updateTransition(expanded, label = "设置展开")
    val progress by transition.animateFloat({ tween(240) }, label = "标题收起") { if (it) 1f else 0f }
    var editingDock by rememberSaveable { mutableStateOf(false) }
    val services = Destination.services
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
        .padding(top = 24.dp, bottom = 24.dp + clearance), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.fillMaxWidth().campusGlass().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(holder.name ?: "校园账号", style = MaterialTheme.typography.titleLarge)
            holder.studentNumber?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        }
        services.groupBy { it.category }.forEach { (category, entries) ->
            Column(Modifier.fillMaxWidth().campusGlass().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(category, style = MaterialTheme.typography.titleMedium)
                entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { service ->
                            Column(Modifier.weight(1f).heightIn(min = 88.dp).clickable(interactionSource = null, indication = null,
                                onClick = { onOpen(service) }).padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Icon(painterResource(service.icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(6.dp))
                                Text(service.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().campusGlass().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null) {
                expanded = !expanded
            }.heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_settings), null,
                    Modifier.width((24 * (1f - progress)).dp).height(24.dp).alpha(1f - progress))
                Text("设置", Modifier.padding(start = (12 * (1f - progress)).dp).offset(y = (-4 * progress).dp),
                    fontSize = (20 - 4 * progress).sp)
            }
            transition.AnimatedVisibility(visible = { it }, enter = expandVertically(tween(240)),
                exit = shrinkVertically(tween(240))) {
                Column {
                    SettingRow(R.drawable.ic_settings, "编辑底部导航", { editingDock = true })
                    SettingRow(R.drawable.ic_timer, "启动时检查更新", { model.setEnabled(!model.automatic) }) {
                        Switch(model.automatic, null)
                    }
                    SettingRow(R.drawable.ic_refresh, if (model.checking) "正在检查…" else "立即检查更新", { model.check(true) }) {
                        Text(model.version, style = MaterialTheme.typography.labelLarge)
                    }
                    SettingRow(R.drawable.ic_logout, "退出登录", logout)
                    SettingRow(R.drawable.ic_github, "GitHub 开源链接", {
                        openError = runCatching { handler.openUri(REPO) }.isFailure
                    })
                    if (openError) Text("无法打开浏览器")
                }
            }
        }
    }
    if (editingDock) DockEditor(services, shortcuts.map { it.title }, { titles ->
        onSave(titles.map { title -> services.first { it.title == title } })
    }) { editingDock = false }
}

@Composable
private fun DockEditor(services: List<Destination>, selected: List<String>, onSave: (List<String>) -> Unit, close: () -> Unit) {
    var draft by remember(selected) { mutableStateOf(selected) }

    val enabled = services
    val visible = draft.mapNotNull { key -> enabled.find { it.title == key } } + enabled.filter { it.title !in draft }
    CampusGlassAlertDialog(onDismissRequest = close, title = { Text("编辑底部导航") },
        text = {
            Column {
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.map { Text(it, Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 5.dp)) }
                    Text("更多", Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 5.dp))
                }
                Text("已启用 ${draft.size} / 3", style = MaterialTheme.typography.labelLarge)
                DockSortList(visible.map { it.title }, draft, onChange = { draft = it })
            }
        }, confirmButton = { TextButton(onClick = { onSave(draft); close() }) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
private fun SettingRow(icon: Int, title: String, click: () -> Unit, accessory: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null, onClick = click).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, Modifier.size(22.dp))
        Text(title, Modifier.weight(1f))
        accessory()
    }
}
