package com.campusbox.hunau.feature.notice

import android.graphics.ImageDecoder
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import com.campusbox.hunau.R
import com.campusbox.hunau.app.appHttpClientBuilder
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.nio.ByteBuffer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoticeScreen(model: NoticeModel, clearance: Dp, showBack: Boolean, back: () -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val visible = remember(model.rows, model.filter) {
        model.rows.filter { model.filter == 0 || it.read == (model.filter == 2) }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showBack) CampusBackButton(back)
            Text("学习通知", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            CampusRefreshAction("刷新学习通知", { if (model.error != null) model.retry() else model.load() }, !model.busy)
        }
        CampusRecordTabs(listOf("全部通知", "未读", "已读"), model.filter, true) {
            model.filter = it
            scope.launch { state.scrollToItem(0) }
        }
        PullToRefreshBox(model.refreshing, { model.load() }, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 6.dp, bottom = clearance + 16.dp + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()),
                verticalArrangement = recordSpacing(visible.isEmpty() && !model.busy && model.error == null, 16.dp)) {
                items(visible, key = { it.uuid }) { row -> NoticeCard(row) { model.open(row) } }
                item {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        when {
                            model.busy -> if (!model.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                            model.error != null -> {
                                Text(model.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                            }
                            else -> {
                                if (visible.isEmpty()) RecordEmpty(R.drawable.ic_service_bell, "暂无通知")
                                if (visible.isNotEmpty() && model.hasMore) CampusGlassButton("加载更多", { model.load(true) })
                            }
                        }
                    }
                }
            }
        }
    }
    model.selected?.let { NoticeDialog(model, it) }
}

@Composable
private fun NoticeCard(row: Notice, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val summary = remember(row) { row.body.removePrefix(row.title).trim().replace(Regex("\\s+"), " ") }
    Column(Modifier.fillMaxWidth().campusGlass().clickable(onClick = open)
        .semantics { stateDescription = if (row.read) "已读" else "未读" }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!row.read) Spacer(Modifier.padding(top = 8.dp).size(8.dp).background(colors.error, CircleShape))
            Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                overflow = TextOverflow.Ellipsis, fontWeight = if (row.read) FontWeight.Medium else FontWeight.Bold)
        }
        if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.bodyLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.sender, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
            Text(row.time.substringAfter("-"), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun NoticeDialog(model: NoticeModel, row: Notice) {
    Dialog(model::close) {
        Box(Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
            val colors = MaterialTheme.colorScheme
            val status = when {
                row.read -> "已读"
                model.marking -> "同步中"
                else -> "未读"
            }
            CampusRecordDetails(
                "通知详情", status, row.title, if (row.read) colors.primary else colors.error,
                radius = 28.dp, scrollState = rememberScrollState()
            ) {
                if (row.sender.isNotBlank() || row.time.isNotBlank()) CampusSection("通知信息") {
                    CampusInfoRow("发布人", row.sender)
                    CampusInfoRow("发布时间", row.time)
                }
                when {
                    model.loadingDetail -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    model.detailError != null -> {
                        Text(model.detailError.orEmpty(), color = colors.error)
                        CampusRefreshAction("刷新通知详情", { model.open(row) })
                    }
                    else -> {
                        if (row.body.isNotBlank()) CampusSection("通知正文") {
                            SelectionContainer { Text(row.body, style = MaterialTheme.typography.bodyLarge) }
                        }
                        if (row.resources.isNotEmpty()) CampusSection("相关附件与链接") {
                            row.resources.forEach { ResourceLink(it) }
                        } else if (row.body.isBlank()) Text("暂无正文")
                        if (model.readError) {
                            Text("已读同步失败", color = colors.error)
                            CampusRefreshAction("同步已读状态", model::mark)
                        }
                    }
                }
                TextButton(model::close, Modifier.fillMaxWidth()) { Text("关闭") }
            }
        }
    }
}

private val images by lazy { appHttpClientBuilder().build() }

@Composable
private fun ResourceLink(item: Resource) {
    val handler = LocalUriHandler.current
    val feedback = com.campusbox.hunau.ui.LocalFeedback.current
    val preview by produceState<ImageBitmap?>(null, item) {
        value = null
        if (item.image && item.url.startsWith("https://")) value = withContext(Dispatchers.IO) {
            runCatching {
                images.newCall(Request.Builder().url(item.url).build()).execute().use { response ->
                    val source = response.body?.source() ?: return@use null
                    if (!response.isSuccessful || source.request(6L * 1024 * 1024)) return@use null
                    val input = ImageDecoder.createSource(ByteBuffer.wrap(source.readByteArray()))
                    ImageDecoder.decodeBitmap(input) { decoder, info, _ ->
                        decoder.setTargetSampleSize(1 + maxOf(info.size.width, info.size.height) / 1200)
                    }.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    TextButton({
        runCatching { handler.openUri(item.url) }.onFailure {
            feedback.show("无法打开该链接", com.campusbox.hunau.ui.FeedbackKind.Failure)
        }
    }, Modifier.fillMaxWidth()) {
        preview?.let { Image(it, item.name, Modifier.fillMaxWidth().heightIn(max = 360.dp)) } ?: run {
            Icon(painterResource(R.drawable.ic_service_receipt), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(item.name, Modifier.weight(1f))
        }
    }
}
