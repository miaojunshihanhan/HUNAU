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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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

internal class Updates(app: Application) : AndroidViewModel(app) {
    private val local = com.campusbox.hunau.app.CampusLocalStore.get(app)
    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    var automatic by mutableStateOf(local.setting("automatic")?.toBoolean() ?: true)
        private set
    var checking by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var release by mutableStateOf<Release?>(null)
        private set
    var showDialog by mutableStateOf(false)
        private set
    var noticeDismissed by mutableStateOf(false)
        private set
    val showNotice get() = release != null && !showDialog && !noticeDismissed

    fun openRelease() { if (release != null) showDialog = true }
    fun dismissNotice() { noticeDismissed = true }
    fun dismiss() {
        showDialog = false
        release = null
        noticeDismissed = false
    }
    fun setEnabled(value: Boolean) {
        automatic = value
        local.setSetting("automatic", value.toString())
    }
    fun check(manual: Boolean) {
        if (checking) return
        val now = System.currentTimeMillis()
        if (!manual) {
            if (!automatic || now - (local.setting("lastAttempt")?.toLongOrNull() ?: 0L) in 0L until 86_400_000L) return
            local.setSetting("lastAttempt", now.toString())
        }
        checking = true
        message = ""
        viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { latestRelease() }
                if (latest != null && compareVersions(latest.tag, version) > 0) {
                    if (manual || automatic) {
                        release = latest
                        showDialog = false
                        noticeDismissed = false
                    }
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

internal data class ServiceItem(val title: String, val category: String, val icon: Int, val enabled: Boolean = false, val open: () -> Unit = {})

@Composable
internal fun Profile(model: Updates, clearance: Dp, holder: CardHolder, logout: () -> Unit,
                     openWater: () -> Unit, openTimetable: () -> Unit, openCard: () -> Unit,
                     openElectricity: () -> Unit, openRecharge: () -> Unit, openTransactions: () -> Unit,
                     openRepair: () -> Unit, openLeave: () -> Unit, openScore: () -> Unit, openNotices: () -> Unit, openHomework: () -> Unit,
                     dockKeys: List<String>, onDockKeysChanged: (List<String>) -> Unit) {
    val handler = LocalUriHandler.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var openError by remember { mutableStateOf(false) }
    val transition = updateTransition(expanded, label = "设置展开")
    val progress by transition.animateFloat({ tween(240) }, label = "标题收起") { if (it) 1f else 0f }
    var editingDock by rememberSaveable { mutableStateOf(false) }
    val services = listOf(
        ServiceItem("门禁码", "校园卡服务", R.drawable.ic_service_qr, true, openCard),
        ServiceItem("校园卡充值", "校园卡服务", R.drawable.ic_service_yuan, true, openRecharge),
        ServiceItem("消费记录", "校园卡服务", R.drawable.ic_service_receipt, true, openTransactions),
        ServiceItem("用水服务", "生活服务", R.drawable.ic_water, true, openWater),
        ServiceItem("宿舍电费", "生活服务", R.drawable.ic_service_bolt, true, openElectricity),
        ServiceItem("后勤报修", "生活服务", R.drawable.ic_service_wrench, true, openRepair),
        ServiceItem("课表", "教务服务", R.drawable.ic_service_calendar, true, openTimetable),
        ServiceItem("成绩查询", "教务服务", R.drawable.ic_service_medal, true, openScore),
        ServiceItem("学习通知", "教务服务", R.drawable.ic_service_bell, true, openNotices),
        ServiceItem("课程作业", "教务服务", R.drawable.ic_service_book, true, openHomework),
        ServiceItem("图书馆预约", "学工服务", R.drawable.ic_service_book),
        ServiceItem("请假申请", "学工服务", R.drawable.ic_service_leave, true, openLeave)
    )
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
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
                                enabled = service.enabled, onClick = service.open).padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Icon(painterResource(service.icon), null, Modifier.size(24.dp), tint = if (service.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .45f))
                                Spacer(Modifier.height(6.dp))
                                Text(service.title, style = MaterialTheme.typography.labelLarge, color = if (service.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f))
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
    if (editingDock) DockEditor(services, dockKeys, onDockKeysChanged) { editingDock = false }
}

@Composable
private fun DockEditor(services: List<ServiceItem>, selected: List<String>, onSave: (List<String>) -> Unit, close: () -> Unit) {
    var draft by remember(selected) { mutableStateOf(selected) }

    val enabled = services.filter { it.enabled }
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
    CampusGlassAlertDialog(onDismissRequest = dismiss, title = { Text("发现新版本 ${release.tag}") },
        text = { Column {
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
