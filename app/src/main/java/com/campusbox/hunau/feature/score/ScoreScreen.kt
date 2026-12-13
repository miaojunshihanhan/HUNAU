package com.campusbox.hunau.feature.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val grades = model.grades
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(16.dp, 16.dp, 16.dp, clearance + 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (showBack) CampusBackButton(back)
        CampusHeader("成绩查询")
        Column(Modifier.fillMaxWidth().campusGlass().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ picking = true }, Modifier.weight(1f), enabled = model.terms.isNotEmpty(),
                    contentPadding = PaddingValues(0.dp)) {
                    Text(model.selected?.name ?: "学期", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = picking)
                }
                CampusIconAction("刷新成绩", model::refresh, !model.busy) {
                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                }
            }
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (grades != null) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    listOf("课程数量" to grades.size.toString(), "总学分" to grades.totalCredits()).forEach { (label, value) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.headlineMedium)
                        }
                    }
                }
            }
        }
        model.error?.let {
            CampusStatusText(it, MaterialTheme.colorScheme.error)
            CampusGlassButton("重试", model::refresh)
        }
        if (!model.busy && model.error == null && grades.isNullOrEmpty()) {
            Text(if (model.terms.isEmpty()) "暂无可查询的学期" else "该学期暂无成绩")
        }
        if (!grades.isNullOrEmpty()) {
            Text("课程成绩", style = MaterialTheme.typography.titleMedium)
            Column(Modifier.fillMaxWidth().campusGlass()) {
                grades.forEachIndexed { index, grade ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { detail = grade }
                        .padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(grade.name, style = MaterialTheme.typography.bodyLarge)
                            val info = listOfNotNull(grade.credit?.let { "$it 学分" }, grade.attribute ?: grade.nature, grade.exam)
                            if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (grade.failed) Text("未通过", color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelMedium)
                        }
                        Box(Modifier.widthIn(max = 100.dp)) {
                            CampusStatusText(grade.score, if (grade.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
    if (picking) CampusGlassAlertDialog(
        onDismissRequest = { picking = false }, title = { Text("选择学期") },
        confirmButton = { TextButton({ picking = false }) { Text("取消") } },
        text = {
            Column {
                model.terms.forEach { term ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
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
    detail?.let { grade ->
        CampusGlassAlertDialog(
            onDismissRequest = { detail = null }, title = { Text("成绩详情") },
            confirmButton = { TextButton({ detail = null }) { Text("关闭") } },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CampusInfoRow("课程名称", grade.name, long = true)
                    CampusInfoRow("成绩", grade.score, if (grade.failed) MaterialTheme.colorScheme.error else null)
                    CampusInfoRow("学分", grade.credit.orEmpty())
                    CampusInfoRow("课程编号", grade.code.orEmpty())
                    CampusInfoRow("课程性质", grade.nature.orEmpty())
                    CampusInfoRow("课程属性", grade.attribute.orEmpty())
                    CampusInfoRow("考试性质", grade.exam.orEmpty())
                }
            }
        )
    }
}
