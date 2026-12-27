package com.campusbox.hunau.feature.score

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScoreScreen(model: ScoreModel, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Grade?>(null) }
    var filter by remember(model) { mutableStateOf(CourseFilter()) }
    val desktop = model.transcript
    val applied = if (desktop != null) filter else CourseFilter()
    val grades = model.grades?.filter(applied::matches)
    var showExams by rememberSaveable { mutableStateOf(false) }
    val coursesState = rememberLazyListState()
    val examsState = rememberLazyListState()
    var examDetail by remember { mutableStateOf<LevelExam?>(null) }
    val owner = LocalLifecycleOwner.current
    val examTab by rememberUpdatedState(showExams)
    val feedback = LocalFeedback.current
    if (model.desktopWarning) LaunchedEffect(model) {
        feedback.show("电脑端教务暂不可用，如需查询详细信息，请稍后重新进入应用查询", FeedbackKind.Failure)
        model.dismissWarning()
    }
    DisposableEffect(owner, model) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) model.resume(examTab)
            if (event == Lifecycle.Event.ON_STOP) model.pause()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); model.pause() }
    }
    val empty = if (showExams) model.exams?.isEmpty() == true && model.examError == null && !model.examBusy
        else !model.busy && model.error == null && grades.isNullOrEmpty()
    LazyColumn(
        Modifier.fillMaxSize(),
        state = if (showExams) examsState else coursesState,
        contentPadding = PaddingValues(16.dp, WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 16.dp,
            16.dp, WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + clearance + 16.dp),
        verticalArrangement = recordSpacing(empty)
    ) {
        if (showBack) item { CampusBackButton(back) }
        item { CampusHeader("成绩查询") }
        item {
            CampusRecordTabs(listOf("课程成绩", "等级考试成绩"), if (showExams) 1 else 0, enabled = true) {
                showExams = it == 1
                if (showExams) model.resume(true)
            }
        }
        model.source(showExams)?.let { source ->
            item { Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (showExams) {
            val records = model.exams
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(records?.let { "考试记录（${it.size}）" } ?: "考试记录",
                        Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    CampusIconAction("刷新等级考试成绩", model::refreshExams, !model.examBusy) {
                        Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                    }
                }
            }
            if (model.examBusy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            model.examError?.let { message ->
                if (records.isNullOrEmpty()) item { CampusStatusText(message, MaterialTheme.colorScheme.error) }
            }
            if (records?.isEmpty() == true && model.examError == null && !model.examBusy) {
                item { RecordEmpty(R.drawable.ic_service_medal, "暂无考试") }
            }
            items(records.orEmpty()) { exam ->
                Column(Modifier.fillMaxWidth().campusGlass()
                    .clickable(onClickLabel = "查看等级考试详情") { examDetail = exam }.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExamHeading(exam.name, exam.passed)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(exam.date, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                        Text(exam.total.ifBlank { exam.grade.ifBlank { "暂无" } },
                            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            return@LazyColumn
        }
        item {
            Column(Modifier.fillMaxWidth().campusGlass().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ picking = true }, Modifier.weight(1f), enabled = model.terms.isNotEmpty(),
                        contentPadding = PaddingValues(0.dp)) {
                        Text(model.selected?.name ?: "学期", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = picking)
                    }
                    if (desktop != null) {
                        RecordFilter("筛选成绩", model.selected?.id.orEmpty() to filter, "" to CourseFilter(), { (id, criteria) ->
                            filter = criteria
                            model.terms.firstOrNull { it.id == id && it != model.selected }?.let(model::select)
                        }) { selection, change ->
                            val (termId, draft) = selection
                            fun update(value: CourseFilter) = change(termId to value)
                            FilterOptions("学期", model.terms.associate { it.id to it.name }, termId) {
                                change(it to draft)
                            }
                            OutlinedTextField(draft.query, { update(draft.copy(query = it)) },
                                Modifier.fillMaxWidth(), singleLine = true, label = { Text("课程名称或编号") })
                            val options = desktop.rows.mapNotNull { it.nature }.distinct().sorted()
                            FilterOptions("课程性质", mapOf("" to "全部") + options.associateWith { it },
                                draft.nature) { update(draft.copy(nature = it)) }
                            FilterOptions("考试性质", mapOf("" to "全部") +
                                desktop.rows.mapNotNull { it.exam }.distinct().sorted().associateWith { it },
                                draft.exam) { update(draft.copy(exam = it)) }
                        }
                    }
                    CampusIconAction("刷新成绩", model::refresh, !model.busy) {
                        Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                    }
                }
                if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!grades.isNullOrEmpty()) {
                    val summary = model.transcript?.summary.orEmpty().takeIf { model.selected?.id == "" && applied == CourseFilter() }.orEmpty()
                    val metrics = listOf("课程数量" to (summary["所修门数"] ?: grades.size.toString()),
                        "总学分" to (summary["所修总学分"] ?: grades.totalCredits())) +
                        listOf("平均学分绩点", "平均成绩").mapNotNull { key -> summary[key]?.let { key to it } }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    ScoreGrid(metrics)
                }
            }
        }
        model.error?.let { message ->
            if (model.transcript == null) item { CampusStatusText(message, MaterialTheme.colorScheme.error) }
        }
        if (!model.busy && model.error == null && grades.isNullOrEmpty()) {
            item { RecordEmpty(R.drawable.ic_service_book, "暂无成绩") }
        }
        if (!grades.isNullOrEmpty()) {
            items(grades) { grade ->
                CourseResult(grade, model.selected?.id == "") { detail = grade }
            }
        }
    }
    if (picking) CampusGlassAlertDialog(
        onDismissRequest = { picking = false }, title = { Text("选择学期") },
        confirmButton = { TextButton({ picking = false }) { Text("取消") } },
        text = {
            Column {
                model.terms.forEach { term ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(interactionSource = null, indication = null) {
                        picking = false
                        if (term != model.selected) model.select(term)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(term == model.selected, null)
                        Text(term.name, Modifier.padding(start = 10.dp))
                    }
                }
            }
        }
    )
    detail?.let { GradeDetails(it) { detail = null } }
    examDetail?.let { exam ->
        CampusGlassAlertDialog(
            onDismissRequest = { examDetail = null },
            title = { ExamHeading("成绩详情", exam.passed) },
            confirmButton = { TextButton({ examDetail = null }) { Text("关闭") } },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(exam.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    CampusInfoRow("考级时间", exam.date)
                    CampusSection("成绩明细") {
                        if (exam.details.isEmpty()) Text("暂无成绩")
                        exam.details.forEach { (label, value) ->
                            CampusInfoRow(label, value, if (label == "总分") MaterialTheme.colorScheme.primary else null)
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun ExamHeading(title: String, passed: Boolean?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold)
        if (passed != null) {
            val ink = if (passed) Color(0xFF137333) else Color(0xFFB3261E)
            Surface(shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, ink),
                color = if (passed) Color(0xFFE6F4EA) else Color(0xFFFCE8E6)) {
                Text(if (passed) "通过" else "未通过", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    color = ink, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CourseResult(grade: Grade, allTerms: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().campusGlass()
            .clickable(interactionSource = null, indication = null, onClickLabel = "查看成绩详情", onClick = open)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(grade.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                if (grade.failed) CampusStatusText("未通过", colors.error)
            }
            val info = listOfNotNull(grade.fields["开课学期"]?.takeIf { allTerms },
                grade.credit?.let { "$it 学分" }, grade.attribute ?: grade.nature, grade.exam)
            if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
        HorizontalDivider()
        ScoreGrid(listOf("总成绩" to grade.score, "平时成绩" to grade.usual,
            "期末成绩" to grade.finalExam, "绩点" to grade.points), grade.failed)
    }
}

@Composable
private fun ScoreGrid(metrics: List<Pair<String, String?>>, failed: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth / LocalDensity.current.fontScale
        val columns = when {
            width < 180.dp -> 1
            width < 264.dp || metrics.any { it.first.length > 4 } && width < 368.dp -> 2
            else -> metrics.size
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            metrics.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { (label, value) ->
                        val total = label == "总成绩"
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            Text(value ?: "—", style = MaterialTheme.typography.titleLarge,
                                fontWeight = if (total) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center, color = when {
                                    total && failed -> colors.error
                                    total -> colors.primary
                                    value == null -> colors.onSurfaceVariant
                                    else -> colors.onSurface
                                })
                        }
                    }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun GradeDetails(grade: Grade, close: () -> Unit) {
    val fields = grade.fields.ifEmpty {
        mapOf("学分" to grade.credit.orEmpty(), "课程编号" to grade.code.orEmpty(),
            "课程性质" to grade.nature.orEmpty(), "课程属性" to grade.attribute.orEmpty(),
            "考试性质" to grade.exam.orEmpty())
    }.filter { (label, value) -> label != "课程名称" && label != "成绩" && value.isNotBlank() }
    val (scores, course) = fields.entries.partition { (label, _) ->
        "成绩" in label || "绩点" in label || label in listOf("平时", "期末", "平时分", "期末分")
    }
    CampusGlassAlertDialog(
        onDismissRequest = close, title = { Text("成绩详情") },
        confirmButton = { TextButton(close) { Text("关闭") } },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("课程名称", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(grade.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("成绩", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(grade.score, Modifier.weight(2f), textAlign = TextAlign.End,
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                        color = if (grade.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
                if (scores.isNotEmpty()) CampusSection("成绩明细") {
                    scores.forEach { (label, value) -> CampusInfoRow(label, value, long = label.length > 5) }
                }
                if (course.isNotEmpty()) CampusSection("课程信息") {
                    course.forEach { (label, value) ->
                        CampusInfoRow(label, value, long = label.length > 5 || value.length > 16 || label == "备注")
                    }
                }
            }
        }
    )
}
