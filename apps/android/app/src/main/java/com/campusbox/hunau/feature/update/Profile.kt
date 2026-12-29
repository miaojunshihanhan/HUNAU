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
    fun consumeMessage() { message = "" }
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
                        // 手动检查直接打开更新详情，自动检查才显示底部提醒动画。
                        showDialog = manual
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
                     openRepair: () -> Unit, openLeave: () -> Unit, openSurvey: () -> Unit, openBus: () -> Unit, openLibrary: () -> Unit, openScore: () -> Unit, openNotices: () -> Unit, openHomework: () -> Unit,
                     dockKeys: List<String>, onDockKeysChanged: (List<String>) -> Unit) {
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
    val services = listOf(
        ServiceItem("门禁码", "校园卡服务", R.drawable.ic_service_qr, true, openCard),
        ServiceItem("校园卡充值", "校园卡服务", R.drawable.ic_service_yuan, true, openRecharge),
        ServiceItem("消费记录", "校园卡服务", R.drawable.ic_service_receipt, true, openTransactions),
        ServiceItem("用水服务", "生活服务", R.drawable.ic_water, true, openWater),
        ServiceItem("宿舍电费", "生活服务", R.drawable.ic_service_bolt, true, openElectricity),
        ServiceItem("后勤报修", "生活服务", R.drawable.ic_service_wrench, true, openRepair),
        ServiceItem("校园巴士", "生活服务", R.drawable.ic_service_bus, true, openBus),
        ServiceItem("课表", "教务服务", R.drawable.ic_service_calendar, true, openTimetable),
        ServiceItem("成绩查询", "教务服务", R.drawable.ic_service_medal, true, openScore),
        ServiceItem("学习通知", "教务服务", R.drawable.ic_service_bell, true, openNotices),
        ServiceItem("课程作业", "教务服务", R.drawable.ic_service_book, true, openHomework),
        ServiceItem("图书馆", "学工服务", R.drawable.ic_service_book, true, openLibrary),
        ServiceItem("请假申请", "学工服务", R.drawable.ic_service_leave, true, openLeave),
        ServiceItem("假期去向问卷", "学工服务", R.drawable.ic_service_survey, true, openSurvey)
    )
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
    val apkUrl = release.apk
    var status by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var installReady by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val apkFile = remember(release.tag) {
        File(context.cacheDir, "HUNAU-update-${release.tag.removePrefix("v").replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk")
    }
    LaunchedEffect(apkFile) {
        if (apkFile.isFile && apkFile.length() > 0L) {
            downloadedApk = apkFile
            downloadProgress = 1f
            installReady = true
            status = "安装包已下载，可以安装更新"
        }
    }
    fun downloadAndInstall(url: String) {
        if (downloading) return
        downloading = true
        installReady = false
        downloadedApk = null
        downloadProgress = 0f
        status = "正在准备下载"
        scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 30_000
                        requestMethod = "GET"
                    }
                    try {
                        if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
                        val file = apkFile
                        val total = connection.contentLengthLong
                        connection.inputStream.use { input ->
                            file.outputStream().use { output ->
                                val buffer = ByteArray(32 * 1024)
                                var downloaded = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    downloaded += count
                                    if (total > 0) withContext(Dispatchers.Main) {
                                        downloadProgress = downloaded.toFloat() / total
                                        status = "正在下载 ${(downloadProgress * 100).toInt()}%"
                                    }
                                }
                            }
                        }
                        file
                    } finally { connection.disconnect() }
                }
                downloadedApk = apk
                installReady = true
                downloadProgress = 1f
                status = "下载完成，请安装更新"
            } catch (error: Exception) {
                apkFile.delete()
                downloadedApk = null
                installReady = false
                status = "下载失败：${error.message ?: "网络错误"}"
            } finally { downloading = false }
        }
    }
    fun installDownloadedApk() {
        val apk = downloadedApk ?: return
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(flags)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
        runCatching {
            val resolver = context.packageManager
            if (installIntent.resolveActivity(resolver) == null) error("系统没有可用的安装程序")
            context.startActivity(installIntent)
        }.onFailure { error -> status = "无法打开安装程序：${error.message ?: "请稍后重试"}" }
    }
    CampusGlassAlertDialog(onDismissRequest = dismiss, title = { Text("发现新版本 ${release.tag}") },
        text = { Column {
            if (release.notes.isBlank()) {
                Text("此版本未提供更新说明。")
            } else {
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
            if (apkUrl == null) Text("此版本暂无可用 APK")
            if (status.isNotEmpty()) Text(status)
            if (downloading) {
                LinearProgressIndicator(progress = { downloadProgress }, Modifier.fillMaxWidth())
                Text("${(downloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
            }
        } },
        dismissButton = {
            if (!downloading && !installReady) Row {
                TextButton(onClick = onDisableReminders) { Text("不再提醒") }
                TextButton(onClick = dismiss) { Text("关闭") }
            }
        },
        confirmButton = {
            when {
                installReady -> TextButton(onClick = ::installDownloadedApk) { Text("安装更新") }
                apkUrl != null && !downloading -> TextButton(onClick = { downloadAndInstall(apkUrl) }) { Text("下载更新") }
            }
        })
}
