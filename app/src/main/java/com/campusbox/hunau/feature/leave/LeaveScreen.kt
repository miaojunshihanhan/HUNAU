package com.campusbox.hunau.feature.leave

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.*
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.*
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
private fun LeaveRecord.statusColor() =
    if (rejected) androidx.compose.ui.graphics.Color.Red else MaterialTheme.colorScheme.primary

@Composable
internal fun LeaveScreen(m: LeaveModel, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    val context = LocalContext.current
    val list = rememberLazyListState()
    val f = m.draft
    val row = m.detail
    var confirm by remember(f,row) { mutableStateOf(false) }
    LaunchedEffect(m.notice) {
        if (m.notice.isNotBlank()) {
            Toast.makeText(context,m.notice,Toast.LENGTH_LONG).show()
            m.notice = ""
        }
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp).padding(bottom = clearance)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            if (showBack || m.child) CampusBackButton { if (m.child) m.back() else back() }
            if (m.child) Text(when {
                f?.original != null -> "修改请假申请"
                f != null -> "新建请假申请"
                else -> "请假详情"
            },style = MaterialTheme.typography.titleLarge)
            else if (m.hasLoadedList || !m.busy) {
                Spacer(Modifier.weight(1f))
                CampusIconAction("刷新请假记录",m::refresh,!m.busy) {
                    Icon(painterResource(R.drawable.ic_refresh),null,Modifier.size(22.dp))
                }
                CampusGlassButton("新建申请",m::create,enabled = !m.busy,compact = true)
            }
        }
        if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (m.error.isNotBlank()) Row(Modifier.heightIn(max = 112.dp),verticalAlignment = Alignment.CenterVertically) {
            Text(m.error,Modifier.weight(1f).verticalScroll(rememberScrollState()),color = MaterialTheme.colorScheme.error)
            m.retry?.let { TextButton(it) { Text("重试") } }
        }
        if (!m.child) {
            if (!m.hasLoadedList && m.busy) return@Column
            var selected by rememberSaveable { mutableIntStateOf(0) }
            val visible = remember(m.rows, selected) {
                m.rows.filter {
                    when (selected) {
                        1 -> it.canEdit || it.fields["SHZT"] == "8"
                        2 -> !it.returned && it.fields["SHZT"] == "9"
                        else -> true
                    }
                }
            }
            LaunchedEffect(selected) { if (list.firstVisibleItemIndex > 0) list.scrollToItem(0) }
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { CampusHeader("请假申请") }
                item { CampusRecordTabs(listOf("全部","待处理","已审核"), selected, !m.busy) { selected = it } }
                if (visible.isEmpty() && m.hasLoadedList && m.error.isBlank()) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text(listOf("暂无请假记录","暂无待处理的申请","暂无已审核的申请")[selected],
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(visible) { r ->
                    CampusRecordSummary(r.type, r.status, r.reason.ifBlank { "请假申请" }, r.length,
                        listOf(r.start,r.end).filter { it.isNotBlank() }.joinToString(" 至 "),
                        Modifier.clickable(interactionSource = null, indication = null,
                            enabled = !m.busy && r.id.isNotBlank()) { m.open(r) }, statusColor = r.statusColor())
                }
            }
        } else if (row != null) {
            LazyColumn(contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    CampusRecordDetails(row.type, row.status, row.reason.ifBlank { "请假申请" },
                        row.statusColor()) {
                        CampusSection("申请信息") {
                            CampusInfoRow("目的地",row.fields["MDDMC"].orEmpty().ifBlank { row.fields["MDD"].orEmpty() })
                            CampusInfoRow("证明附件",when (row.fields["HAS_FILE"]) {
                                "1" -> "已上传"
                                "0" -> "无"
                                else -> ""
                            })
                        }
                        CampusSection("请假时间") {
                            CampusInfoRow("开始时间",row.start)
                            CampusInfoRow("结束时间",row.end)
                            CampusInfoRow("请假时长",row.length)
                        }
                    }
                }
                if (row.canEdit) item {
                    OutlinedButton(m::edit, Modifier.fillMaxWidth(), enabled = !m.busy) { Text("修改申请") }
                }
                if (row.canCancel) item {
                    CampusActionButton("撤销申请", { confirm = true }, Modifier.fillMaxWidth(),
                        enabled = !m.busy, destructive = true)
                } else if (row.reportUrl != null) {
                    item {
                        OutlinedButton({ m.download(context.applicationContext.contentResolver) },
                            Modifier.fillMaxWidth(), enabled = !m.busy) { Text("下载PDF请假条") }
                    }
                    item {
                        OutlinedButton({ m.saveImages(context.applicationContext) },
                            Modifier.fillMaxWidth(), enabled = !m.busy) { Text("保存请假条图片") }
                    }
                }
            }
        } else if (f != null) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LeaveForm(m,f)
                CampusActionButton(if (f.original == null) "提交申请" else "重新提交",
                    { confirm = true },Modifier.fillMaxWidth().heightIn(min = 54.dp),f.valid && !m.busy)
            }
        }
    }
    if (confirm) {
        val action = when {
            f?.original != null -> "重新提交"
            f != null -> "提交"
            else -> "撤销"
        }
        CampusGlassAlertDialog(onDismissRequest = { confirm = false },title = { Text("确认${action}请假申请？") },
            text = {
                Column {
                    CampusInfoRow("类型",f?.type?.label ?: row?.type.orEmpty())
                    CampusInfoRow("开始时间",f?.start ?: row?.start.orEmpty())
                    CampusInfoRow("结束时间",f?.end ?: row?.end.orEmpty())
                    CampusInfoRow("事由",f?.reason ?: row?.reason.orEmpty(),long = true)
                    CampusInfoRow("附件",f?.file?.first.orEmpty())
                }
            }, confirmButton = { TextButton({ confirm = false; m.confirm() }) { Text("确认$action") } },
            dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    }
}

@Composable
private fun FormSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(title, Modifier.padding(top = 4.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun SelectionRow(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().campusGlass(16.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val muted = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f)
        val ink = if (enabled && value.isNotBlank()) colors.onSurface else muted
        val display = value.ifBlank { "请选择" }
        BoxWithConstraints(Modifier.weight(1f)) {
            if (maxWidth < 260.dp * LocalDensity.current.fontScale || label.length > 8) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, color = muted, fontSize = 15.sp)
                    Text(display, color = ink, fontSize = 16.sp)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = muted, fontSize = 15.sp)
                    Text(display, Modifier.weight(1f).padding(start = 8.dp), color = ink,
                        fontSize = 16.sp, textAlign = TextAlign.End)
                }
            }
        }
        Text("›", Modifier.padding(start = 10.dp), color = muted, fontSize = 22.sp)
    }
}

@Composable
private fun SelectField(label: String, options: List<Choice>, value: String, enabled: Boolean, set: (Choice) -> Unit) {
    var open by remember(options) { mutableStateOf(false) }
    SelectionRow(label, options.find { it.id == value }?.label.orEmpty(), enabled) { open = true }
    if (open) CampusGlassDialog({ open = false }) {
        Column(Modifier.padding(16.dp)) {
            Text(label,style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(options) { option ->
                    TextButton({ open = false; set(option) },Modifier.fillMaxWidth()) {
                        Text(option.label,Modifier.weight(1f))
                        if (option.id == value) Text("已选")
                    }
                }
            }
        }
    }
}

private val zone = ZoneId.of("Asia/Shanghai")
private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@Composable
private fun LeaveForm(m: LeaveModel, f: Draft) {
    val resolver = LocalContext.current.contentResolver
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) m.attach(resolver,uri)
    }
    val enabled = !m.busy
    var choosing by remember { mutableStateOf("") }
    FormSection("请假信息") {
        SelectField("请假类型 *",f.types,f.type?.id.orEmpty(),enabled) { f.type = it }
        for (label in listOf("开始时间","结束时间")) {
            val value = if (label == "开始时间") f.start else f.end
            SelectionRow("$label *", value, enabled) { choosing = label }
        }
        if (f.start.isNotBlank() && f.end.isNotBlank() && f.end <= f.start)
            Text("结束时间须晚于开始时间",color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        f.length?.let {
            Text("请假时长  ${duration(it.first,it.second)}", color = MaterialTheme.colorScheme.primary,
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        CampusTextField(f.reason,{ f.reason = it },"请假事由 *",enabled,singleLine = false, minLines = 4)
    }
    FormSection("联系信息") {
        CampusTextField(f.contact, { f.contact = it }, "联系人 *", enabled)
        CampusTextField(f.phone, { f.phone = it }, "联系电话 *", enabled,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone))
        if (f.phone.isNotEmpty() && !f.validPhone) {
            Text("请输入正确的 11 位手机号", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        CampusTextField(f.companions, { f.companions = it }, "同行人员（选填）", enabled)
    }
    FormSection("离校信息") {
        LeaveSwitch("是否离校", f.leaving, enabled) { f.leaving = it }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LeaveSwitch("是否回宿舍", f.returnsDorm, enabled) { f.returnsDorm = it }
    }
    if (f.leaving) FormSection("目的地") {
        LeaveSwitch("是否出市", f.outsideCity, enabled) {
            f.outsideCity = it
            if (!it) f.outsideProvince = false
        }
        if (f.outsideCity) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LeaveSwitch("是否出省", f.outsideProvince, enabled) { f.outsideProvince = it }
        }
        if (f.regions.isEmpty()) Text("地区列表为空，请返回后重试", color = MaterialTheme.colorScheme.error)
        for (index in 0..f.area.size) {
            val options = if (index == 0) f.regions else f.area[index-1].children
            if (options.isEmpty()) break
            SelectField((listOf("省份","城市","区县").getOrNull(index) ?: "地区") + " *",options,
                f.area.getOrNull(index)?.id.orEmpty(),enabled) { f.area = f.area.take(index) + it }
        }
        CampusTextField(f.destination, { f.destination = it }, "详细目的地 *", enabled)
        CampusTextField(f.notes, { f.notes = it }, "离校备注（选填）", enabled)
    }
    if (f.spec.extras.isNotEmpty()) FormSection("补充信息") {
        f.spec.extras.forEach { field ->
            val label = field.label + if (field.required) " *" else ""
            val value = f.values[field.name].orEmpty()
            if (field.options.isEmpty()) CampusTextField(value,{ f.values[field.name] = it },label,enabled)
            else SelectField(label,field.options,value,enabled) { f.values[field.name] = it.id }
        }
    }
    FormSection(if (f.spec.fileRequired) "证明附件 *" else "证明附件（选填）") {
        if (f.spec.accept.isNotBlank()) Text("支持格式  ${f.spec.accept}",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        if (f.original?.fields?.get("HAS_FILE") == "1" && f.file == null)
            Text("原申请有附件，请重新选择需要提交的证明材料。")
        f.file?.let { Text(it.first, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
        CampusGlassButton(if (f.file == null) "选择附件" else "替换附件",
            { pick.launch(arrayOf("*/*")) },Modifier.fillMaxWidth(),enabled)
        if (f.file != null) TextButton({ f.file = null },enabled = enabled) { Text("移除附件") }
    }
    if (choosing.isNotEmpty()) {
        val start = choosing == "开始时间"
        val initial = (if (start) f.start else f.end.ifBlank { f.start }).takeIf { it.isNotEmpty() }
            ?.let { LocalDateTime.parse(it,format).atZone(zone).toInstant().toEpochMilli() }
        CampusDateTimePicker(initial,true,"选择$choosing",{ choosing = "" }) {
            val value = Instant.ofEpochMilli(it).atZone(zone).format(format)
            if (start) f.start = value else f.end = value
            choosing = ""
            m.calculate()
        }
    }
}

@Composable
private fun LeaveSwitch(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = change).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 16.sp)
        Switch(checked, null, enabled = enabled)
    }
}
