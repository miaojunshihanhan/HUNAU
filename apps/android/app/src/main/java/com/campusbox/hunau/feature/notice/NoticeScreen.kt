package com.campusbox.hunau.feature.notice

import com.campusbox.hunau.feature.homework.openStudyApp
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
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoticeScreen(model: NoticeModel, clearance: Dp, showBack: Boolean,
    onHomework: () -> Unit = {}, onSurvey: (String) -> Unit = {}, back: () -> Unit) {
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
        val feedback = LocalFeedback.current
        LaunchedEffect(model.error) { model.error?.let { feedback.show(it,FeedbackKind.Failure) } }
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
                                TextButton(model::retry) { Text("重试") }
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
    model.selected?.let { row ->
        NoticeDialog(model, row, { model.close(); onHomework() }, { model.close(); onSurvey(row.title) }) }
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
private fun NoticeDialog(model: NoticeModel, row: Notice, homework: () -> Unit, survey: () -> Unit) {
    val feedback = remember(row.uuid) { FeedbackState() }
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
                            SelectionContainer { Text(remember(row.html, row.body) { formattedNotice(row) }, style = MaterialTheme.typography.bodyLarge) }
                        }
                        if (row.resources.isNotEmpty()) CampusSection("相关附件与链接") {
                            row.resources.forEach { ResourceLink(row, it, homework, survey, feedback) }
                        } else if (row.body.isBlank()) Text("暂无正文")
                        if (model.readError) {
                            Text("已读同步失败", color = colors.error)
                            CampusRefreshAction("同步已读状态", model::mark)
                        }
                    }
                }
                TextButton(model::close, Modifier.fillMaxWidth()) { Text("关闭") }
            }
            CampusFeedbackHost(feedback, Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun ResourceLink(row: Notice, item: Resource, homework: () -> Unit,
                         survey: () -> Unit, feedback: FeedbackState) {
    val context = LocalContext.current
    val handler = LocalUriHandler.current
    TextButton({
        when {
            item.homework -> homework()
            row.opensSurvey(item) -> survey()
            item.image || item.file -> if (!openStudyApp(context, row.studyLink)) {
                feedback.show("无法打开学习通，请检查是否已安装并启用", FeedbackKind.Failure)
            }
            else -> runCatching { handler.openUri(item.url) }.onFailure {
                feedback.show("无法打开该链接", FeedbackKind.Failure)
            }
        }
    }, Modifier.fillMaxWidth()) {
        Icon(painterResource(R.drawable.ic_service_receipt), null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (item.homework) "前往课程作业" else item.name, Modifier.weight(1f))
    }
}
