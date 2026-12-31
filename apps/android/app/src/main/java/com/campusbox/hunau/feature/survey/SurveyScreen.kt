package com.campusbox.hunau.feature.survey

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.shared.studentaffairs.StudentClient

import com.campusbox.hunau.navigation.ChildBack
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.*
import java.time.*
import kotlinx.coroutines.*

private val states = listOf("全部","待填写","已提交","已截止")
@Composable
internal fun SurveyScreen(account:CampusSession,secondary:Boolean,bottom:Dp,noticeTitle:String?=null,consumed:()->Unit={},back:()->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val listFeedback = LocalFeedback.current
    val detailFeedback = remember(account) { FeedbackState() }
    val api=remember(account) { StudentClient(account, REF) }
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<SurveyRow>?>(null) }
    var filter by remember { mutableIntStateOf(0) }
    var paper by remember { mutableStateOf<Paper?>(null) }
    val answers=remember { mutableStateMapOf<String,List<String>>() }
    var confirm by remember { mutableStateOf(false) }
    fun runJob(block:suspend ()->Unit) {
        if(busy) return
        busy=true
        message=""
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = if (e is SessionExpired) "请重新登录" else "问卷加载失败，请刷新重试"
            } finally {
                busy = false
            }
        }
    }
    suspend fun showPaper(row: SurveyRow) {
        val detail = withContext(Dispatchers.IO) { api.openPaper(row) }
        answers.clear()
        detail.fields.forEach { answers[it.id] = it.initial }
        paper = detail
    }
    fun refresh()=runJob {
        val list = withContext(Dispatchers.IO){ api.surveys() }
        rows = list
        if (noticeTitle != null) {
            consumed()
            // 仅唯一匹配时进入具体问卷，避免同名或通用通知误开其他任务。
            val match = list.singleOrNull { it.title == noticeTitle }
                ?: list.singleOrNull { it.title.length >= 4 && it.title in noticeTitle }
            if (match != null) showPaper(match)
        }
    }
    LaunchedEffect(account){ refresh() }
    val p=paper
    fun close(){ if(!busy){ if(p==null) back() else { paper=null; answers.clear(); message=""; detailFeedback.current=null } } }
    Box(Modifier.fillMaxSize()) {
        ChildBack(p != null, busy, { close() }) {
            Column(Modifier.fillMaxSize().imePadding().padding(horizontal=16.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Row {
                    if(secondary || p!=null) CampusBackButton { close() }
                    Spacer(Modifier.weight(1f))
                    if(p==null) CampusRefreshAction("刷新假期去向问卷", { refresh() }, enabled = !busy)
                }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                LaunchedEffect(message) {
                    if (message.isNotBlank()) (if (p==null) listFeedback else detailFeedback).show(message,FeedbackKind.Failure)
                }
                if(p==null){
                    CampusHeader("假期去向问卷")
                    CampusRecordTabs(states.take(3),filter,!busy){filter=it}
                    val shown=rows.orEmpty().filter { filter==0 || it.status==filter }
                    val empty=rows!=null && shown.isEmpty() && !busy && message.isBlank()
                    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=bottom+WindowInsets.safeDrawing.exclude(WindowInsets.ime).asPaddingValues().calculateBottomPadding()),verticalArrangement=recordSpacing(empty)){
                        if(empty) item { RecordEmpty(R.drawable.ic_service_survey,"暂无问卷") }
                        items(shown){ row ->
                            Column(Modifier.fillMaxWidth().campusGlass().clickable(enabled=!busy){
                                runJob { showPaper(row) }
                            }.padding(16.dp)){
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(row.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                    if (row.done) CampusResultBadge(states[row.status], success = true)
                                }
                                if (!row.done) Text(states[row.status],color=MaterialTheme.colorScheme.primary)
                                Text(row.start+" 至 "+row.end,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                } else Box(Modifier.weight(1f).fillMaxWidth()) {
                    val density = LocalDensity.current
                    var actionHeight by remember(p.row.task) { mutableStateOf(64.dp) }
                    val edit=p.editable && !busy
                    val inset = if (WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp) 0.dp
                        else bottom + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    // 只给列表末尾留出按钮高度，滚动内容可以从透明边距下方经过。
                    val endPadding = inset + if (p.editable) actionHeight + 12.dp else 0.dp
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = endPadding),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            val status = p.row.status
                            val colors = MaterialTheme.colorScheme
                            val tone = when (status) {
                                1 -> colors.primary
                                2 -> colors.tertiary
                                else -> colors.onSurfaceVariant
                            }
                            CampusRecordDetails("假期去向问卷", states[status], p.row.title, tone,
                                statusContent = if (p.row.done) { { CampusResultBadge(states[status], success = true) } } else null
                            ) {
                                CampusSection("填写时间") {
                                    CampusInfoRow("开始时间", p.row.start, colors.primary)
                                    CampusInfoRow("截止时间", p.row.end, colors.error)
                                }
                            }
                        }
                        item {
                            Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                p.fields.forEachIndexed { index, q ->
                                    if (index > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                                    val values = answers[q.id].orEmpty()
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text((index + 1).toString() + ".", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                                        Text(q.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                        if (q.required) Text("必填", color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.labelLarge)
                                    }
                                    if (!p.editable) {
                                        val answer = values.joinToString("、") { value ->
                                            q.choices.firstOrNull { it.first == value }?.second ?: value
                                        }
                                        Text(answer.ifBlank { "未填写" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        return@forEachIndexed
                                    }
                                    q.choices.forEach { (id,name) ->
                                        FilterChip(id in values,{
                                            answers[q.id]=when {
                                                !q.multi -> listOf(id)
                                                id in values -> values-id
                                                else -> values+id
                                            }
                                        }, { Text(name) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                            enabled = edit, colors = campusChoiceColors(), shape = MaterialTheme.shapes.medium)
                                    }
                                    if(q.kind in listOf("3","4") && q.choices.isEmpty()) {
                                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            TextButton(onClick={
                                                val start=runCatching { LocalDate.parse(values.firstOrNull()) }.getOrDefault(LocalDate.now())
                                                android.app.DatePickerDialog(context,{ _,year,month,day ->
                                                    answers[q.id]=listOf(LocalDate.of(year,month+1,day).toString())
                                                },start.year,start.monthValue-1,start.dayOfMonth).show()
                                            },enabled=edit){ Text(values.firstOrNull().orEmpty().ifBlank { "选择日期" }) }
                                            if(edit && !q.required && !values.firstOrNull().isNullOrBlank())
                                                TextButton(onClick={answers[q.id]=emptyList()}){ Text("清除日期") }
                                        }
                                    } else if (q.choices.isEmpty()) TextField(
                                        values.firstOrNull().orEmpty(), { answers[q.id] = listOf(it) },
                                        shape = MaterialTheme.shapes.medium,
                                        colors = TextFieldDefaults.colors(
                                            focusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = .12f),
                                            unfocusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = .06f),
                                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent
                                        ),
                                        modifier = Modifier.fillMaxWidth(), readOnly = !edit,
                                        placeholder = { Text(if (q.kind == "2") "电话号码" else "请输入") },
                                        keyboardOptions=KeyboardOptions(keyboardType=if(q.kind=="2") KeyboardType.Phone else KeyboardType.Text))
                                }
                            }
                        }
                        if(p.editable && p.key.isBlank()) item { Text("问卷缺少提交标识，请刷新重试") }
                    }
                    if (p.editable) {
                        CampusActionButton(
                            label = if (p.row.done) "重新提交" else "提交问卷",
                            onClick = {
                                val bad = p.fields.find { !it.valid(answers[it.id].orEmpty()) }
                                if (bad != null) message = "请检查：" + bad.title else confirm = true
                            },
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .padding(bottom = inset)
                                .onSizeChanged { actionHeight = with(density) { it.height.toDp() } }
                                .padding(8.dp),
                            enabled = edit && p.key.isNotBlank()
                        )
                    }
                }
            }
        }
        if (p != null) CampusFeedbackHost(detailFeedback, Modifier
            .align(Alignment.TopCenter).statusBarsPadding())
    }
    if(confirm && p!=null) CampusGlassAlertDialog({confirm=false},{Text(if (p.row.done) "确认重新提交问卷？" else "确认提交问卷？")},{
        TextButton(onClick={
            confirm=false
            val snapshot=answers.toMap()
            runJob {
                if (!p.editable) {
                    detailFeedback.show("问卷已截止", FeedbackKind.Failure)
                    return@runJob
                }
                val result = withContext(Dispatchers.IO) { runCatching { api.sendPaper(p,snapshot) }.getOrNull() }
                if (result == false) {
                    detailFeedback.show("提交失败，请检查答案", FeedbackKind.Failure)
                    return@runJob
                }
                // 已提交的旧状态不能证明重新提交成功，超时只核对，不重发。
                val latest = withContext(Dispatchers.IO) { runCatching { api.surveys() }.getOrNull() }
                if (result != true && (p.row.done || latest?.any { it.task == p.row.task && it.done } != true)) {
                    detailFeedback.show("提交结果未确认，请刷新核对", FeedbackKind.Pending)
                    return@runJob
                }
                rows = (latest ?: rows.orEmpty()).map {
                    if (it.task == p.row.task) it.copy(done = true) else it
                }
                detailFeedback.current = null
                paper = null
                answers.clear()
                val title = if (p.row.done) "问卷已重新提交" else "问卷已提交"
                listFeedback.show(title + if (latest == null) "，列表刷新失败" else "")
            }
        }){Text("确认")}
    },{TextButton(onClick={confirm=false}){Text("取消")}})
}
