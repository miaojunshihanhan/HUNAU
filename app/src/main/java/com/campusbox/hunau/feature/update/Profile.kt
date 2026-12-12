package com.campusbox.hunau.feature.update

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import com.campusbox.hunau.R
import com.campusbox.hunau.feature.payment.CardHolder
import android.app.Application
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

internal class Updates(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("updates", 0)
    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    var automatic by mutableStateOf(prefs.getBoolean("automatic", true))
        private set
    var checking by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var release by mutableStateOf<Release?>(null)
        private set

    fun dismiss() { release = null }
    fun setEnabled(value: Boolean) {
        automatic = value
        prefs.edit().putBoolean("automatic", value).apply()
    }
    fun check(manual: Boolean) {
        if (checking) return
        val now = System.currentTimeMillis()
        if (!manual) {
            if (!automatic || now - prefs.getLong("lastAttempt", 0) in 0L until 86_400_000L) return
            prefs.edit().putLong("lastAttempt", now).apply()
        }
        checking = true
        message = ""
        viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { latestRelease() }
                if (latest != null && compareVersions(latest.tag, version) > 0) {
                    if (manual || automatic) release = latest
                } else if (manual) message = if (latest == null) "暂无稳定版本" else "已是最新版本"
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalArgumentException) {
                if (manual) message = "无法识别版本号"
            } catch (_: Exception) {
                if (manual) message = "无法检查更新，请检查网络后重试"
            } finally {
                checking = false
            }
        }
    }
}

@Composable
internal fun Profile(model: Updates, clearance: Dp, holder: CardHolder, logout: () -> Unit, openWater: () -> Unit) {
    val handler = LocalUriHandler.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var openError by remember { mutableStateOf(false) }
    val transition = updateTransition(expanded, label = "设置展开")
    val progress by transition.animateFloat({ tween(240) }, label = "标题收起") { if (it) 1f else 0f }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(top = 24.dp, bottom = 24.dp + clearance), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.fillMaxWidth().campusGlass().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(holder.name ?: "校园账号", style = MaterialTheme.typography.headlineMedium)
            holder.studentNumber?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        }
        Row(Modifier.fillMaxWidth().campusGlass().padding(12.dp)) {
            Column(Modifier.weight(1f).clickable(interactionSource = null, indication = null, onClick = openWater).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(R.drawable.ic_water), null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
                Text("用水服务", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.weight(2f))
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
            transition.AnimatedVisibility(visible = { it }, enter = expandVertically(tween(240)) + fadeIn(tween(240)),
                exit = shrinkVertically(tween(240)) + fadeOut(tween(240))) {
                Column {
                    SettingRow(R.drawable.ic_timer, "启动时检查更新", { model.setEnabled(!model.automatic) }) {
                        Switch(model.automatic, null)
                    }
                    SettingRow(R.drawable.ic_refresh, if (model.checking) "正在检查…" else "立即检查更新", { model.check(true) }) {
                        Text(model.version, style = MaterialTheme.typography.labelLarge)
                    }
                    if (model.message.isNotEmpty()) {
                        Text(model.message)
                        TextButton(onClick = { openError = runCatching { handler.openUri("$REPO/releases") }.isFailure }) { Text("查看发布页") }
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

@Composable
internal fun UpdateDialog(release: Release, dismiss: () -> Unit, onDisableReminders: () -> Unit) {
    val routes = release.apk?.let(::downloadRoutes).orEmpty()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var probing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val handler = LocalUriHandler.current
    fun open(url: String) {
        status = if (runCatching { handler.openUri(url) }.isFailure) "无法打开浏览器" else ""
    }
    AlertDialog(modifier = Modifier.campusGlass(28.dp), containerColor = Color.Transparent,
        onDismissRequest = dismiss, title = { Text("发现新版本 ${release.tag}") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            if (release.notes.isBlank()) {
                Text("此版本未提供更新说明。")
            } else {
                val context = LocalContext.current
                val renderer = remember(context) { Markwon.create(context) }
                val markdown = remember(renderer, release.notes) { renderer.toMarkdown(release.notes) }
                val textColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
                val linkColor = MaterialTheme.colorScheme.primary.toArgb()
                AndroidView(
                    factory = { TextView(it) },
                    modifier = Modifier.fillMaxWidth(),
                    update = { view ->
                        view.setTextColor(textColor)
                        view.setLinkTextColor(linkColor)
                        if (view.tag !== markdown) {
                            renderer.setParsedMarkdown(view, markdown)
                            view.tag = markdown
                        }
                    }
                )
            }
            if (routes.isEmpty()) Text("此版本暂无通用 APK")
            if (status.isNotEmpty()) Text(status)
            if (routes.isNotEmpty()) TextButton(onClick = { expanded = !expanded }) { Text("备用下载") }
            if (expanded) routes.forEach { (name, url) ->
                TextButton(onClick = { open(url) }, enabled = !probing) { Text(name) }
            }
            TextButton(onClick = { open("$REPO/releases/latest") }) { Text("查看发布页") }
        } },
        dismissButton = {
            Row {
                TextButton(onClick = onDisableReminders) { Text("不再提醒") }
                TextButton(onClick = dismiss) { Text("关闭") }
            }
        },
        confirmButton = {
            if (routes.isNotEmpty()) TextButton(enabled = !probing, onClick = {
                probing = true
                scope.launch {
                    try {
                        for ((name, url) in routes) {
                            status = "正在连接 $name"
                            if (withContext(Dispatchers.IO) { reachableApk(url) }) {
                                open(url)
                                return@launch
                            }
                        }
                        expanded = true
                        status = "线路暂不可用，可手动选择或前往发布页。"
                    } finally { probing = false }
                }
            }) { Text(if (probing) "正在选择线路…" else "下载更新") }
        })
}
