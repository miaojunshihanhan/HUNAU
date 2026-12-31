package com.campusbox.hunau.feature.update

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
internal class Updates(app: Application) : AndroidViewModel(app) {
    private val local = com.campusbox.hunau.core.storage.CampusLocalStore.get(app)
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
