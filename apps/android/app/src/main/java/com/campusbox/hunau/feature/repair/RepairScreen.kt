package com.campusbox.hunau.feature.repair

import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.Color
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.nio.ByteBuffer

@Composable
private fun RepairFolders(selected: Folder, enabled: Boolean, onSelect: (Folder) -> Unit) {
    CampusRecordTabs(Folder.entries.map { it.title }, selected.ordinal, enabled) { onSelect(Folder.entries[it]) }
}

@Preview(widthDp = 360)
@Preview(widthDp = 320, fontScale = 2f)
@Preview(widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun RepairFoldersPreview() {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Folder.entries.forEach { RepairFolders(it, enabled = true) {} }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepairScreen(m: RepairModel, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    val context = LocalContext.current
    var creating by remember { mutableStateOf(false) }
    val f = m.form
    val homeState = rememberLazyListState()
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        OperationResult(m.notice) { m.notice = "" }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            if (showBack || m.child) CampusBackButton { if (m.child) m.back() else back() }
            if (m.child) Text(f?.catalog?.title ?: if (m.detail != null) "工单详情" else "后勤报修",
                style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            if (!m.child) {
                CampusIconAction("刷新工单",{ m.refresh() },!m.busy) {
                    Icon(painterResource(R.drawable.ic_refresh),null,Modifier.size(22.dp))
                }
                CampusGlassButton("新建报修", { creating = true }, enabled = !m.busy, compact = true)
            }
        }
        if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val errors = com.campusbox.hunau.ui.LocalFeedback.current
        LaunchedEffect(m.error) {
            if (m.error.isNotBlank()) errors.show(m.error,com.campusbox.hunau.ui.FeedbackKind.Failure)
        }
        if (m.error.isNotBlank()) {
            if (m.child && m.retryable) CampusRefreshAction("刷新报修信息", m::retry, !m.busy)
        }
        when {
            !m.child -> LazyColumn(Modifier.weight(1f),state = homeState,
                contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp + clearance + WindowInsets.safeDrawing.exclude(WindowInsets.ime).asPaddingValues().calculateBottomPadding()),verticalArrangement = recordSpacing(m.orders.isEmpty() && !m.busy && m.error.isBlank(), 12.dp)) {
                item { CampusHeader("后勤报修") }
                item {
                    RepairFolders(m.folder, enabled = !m.busy) { m.refresh(it) }
                }
                if (m.orders.isEmpty() && !m.busy && m.error.isBlank()) item {
                    RecordEmpty(R.drawable.ic_service_wrench, if (m.folder == Folder.Draft) "暂无草稿" else "暂无工单")
                }
                items(m.orders,key = { it.id }) { order ->
                    Summary(order,Modifier.clickable(interactionSource = null, indication = null, enabled = !m.busy) { m.open(order) })
                }
                if (m.more && m.error.isEmpty()) item {
                    TextButton({ m.refresh(append = true) },Modifier.fillMaxWidth(),enabled = !m.busy) { Text("加载更多") }
                }
            }
            f != null -> Box(Modifier.weight(1f).fillMaxWidth()) {
                val density = LocalDensity.current
                var actionsHeight by remember { mutableStateOf(64.dp) }
                LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(top = 12.dp, bottom = actionsHeight + 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(f.fields.filterNot { it.hidden },key = { it.key }) { field -> Input(m,field) }
                }
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .onSizeChanged { actionsHeight = with(density) { it.height.toDp() } }
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (f.draft.isNotBlank() && f.draft != f.submit)
                        CampusOutlinedButton({ m.submit(true) },Modifier.weight(1f),enabled = !m.busy && !m.uncertain) { Text("保存草稿") }
                    CampusActionButton("提交报修", { m.submit(false) }, Modifier.weight(1f),
                        enabled = !m.busy && !m.uncertain && !m.dateBlocked && f.submit.isNotBlank())
                }
            }
            else -> m.detail?.let { DetailPage(m,it,clearance) }
        }
    }
    if (creating) CampusGlassDialog({ creating = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text("选择报修类型",style = MaterialTheme.typography.titleLarge)
            val icons = listOf(R.drawable.ic_service_wrench,R.drawable.ic_service_bolt,R.drawable.ic_service_qr,R.drawable.ic_settings)
            catalogs.forEachIndexed { index,c ->
                Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null) { creating = false; m.edit(c) }.padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(painterResource(icons[index]),null,Modifier.size(24.dp),tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(c.title,style = MaterialTheme.typography.titleMedium)
                        Caption(c.subtitle)
                    }
                }
            }
        }
    }
    if (m.leaving && f != null) CampusGlassAlertDialog(onDismissRequest = { m.leaving = false },
        title = { Text("保留未保存的修改？") },
        text = { Text("已上传或删除的附件会立即同步到平台。") },
        confirmButton = {
            if (f.draft.isNotBlank() && f.draft != f.submit) TextButton({ m.submit(true) }) { Text("保存草稿") }
            else TextButton({ m.leaving = false }) { Text("继续编辑") }
        },dismissButton = { TextButton(m::discard) { Text("放弃修改") } })
}

@Composable
private fun Caption(text: String) {
    if (text.isNotBlank()) Text(text,style = MaterialTheme.typography.bodyMedium,color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Summary(o: Order, modifier: Modifier = Modifier) {
    CampusRecordSummary(o.catalog?.title ?: o.raw.first("service_catalog"), o.status, o.title,
        o.location, dateText(o.raw.first("start_time","create_time")), modifier)
}

@Composable
private fun DetailPage(m: RepairModel,d: Detail, clearance: Dp) {
    val o = d.order
    var pending by remember(d) { mutableStateOf<JSONObject?>(null) }
    LazyColumn(contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp + clearance + WindowInsets.safeDrawing.exclude(WindowInsets.ime).asPaddingValues().calculateBottomPadding()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { RepairDetails(m,d) }
        if (d.incomplete) item {
            Text("部分详情加载失败")
            CampusRefreshAction("刷新工单详情", { m.open(o) }, !m.busy)
        }
        items(d.actions) { action ->
            CampusOutlinedButton({ pending = action },Modifier.fillMaxWidth(),enabled = !m.busy && !m.uncertain) {
                Text(action.first("display_name","name"))
            }
        }
    }
    pending?.let { action ->
        Confirm("确认对该工单执行「${action.first("display_name","name")}」？",{ pending = null }) {
            pending = null
            m.act(action)
        }
    }
}

@Composable
private fun Confirm(question: String, close: () -> Unit, confirm: () -> Unit) {
    CampusGlassAlertDialog(onDismissRequest = close,title = { Text(question) },
        confirmButton = { TextButton(confirm) { Text("确认") } },
        dismissButton = { TextButton(close) { Text("返回") } })
}

@Composable
private fun Input(m: RepairModel,f: Field) {
    val current = m.values[f.key]
    val value = current as? String ?: current.display()
    val waiting = (f.building || f.slot) && f.parent.isNotEmpty() && m.values[f.parent].display().isBlank()
    val enabled = !m.busy && !m.uncertain && !f.readonly && !waiting && !(f.slot && m.dateBlocked)
    val label = f.label + if (f.required) " *" else ""
    val context = LocalContext.current
    var selecting by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    Column {
        when {
            f.upload -> {
                Text(label,style = MaterialTheme.typography.titleMedium)
                m.files[f.key].orEmpty().forEach { Attachment(m,it,if (enabled) f else null) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                    if (uri != null) m.upload(f,context.contentResolver,uri)
                }
                if (!f.readonly) CampusOutlinedButton({ picker.launch("image/*") },enabled = enabled) { Text("添加图片") }
            }
            f.key == "yyrq" && m.week.isNotEmpty() -> {
                Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f),style = MaterialTheme.typography.titleMedium)
                    CampusIconAction("刷新预约日期",m::refreshWeek,enabled) {
                        Icon(painterResource(R.drawable.ic_refresh),null,Modifier.size(22.dp))
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(m.week,key = { it }) { day ->
                        val result = m.days[day]
                        val weekend = isBookingWeekend(day)
                        val pending = !weekend && !m.days.containsKey(day)
                        val full = result?.soldOut == true
                        val available = !weekend && result?.bookable == true
                        val selected = timestamp(value) == day
                        val color = when {
                            available -> MaterialTheme.colorScheme.primary
                            weekend || full || pending -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.error
                        }
                        val status = when {
                            weekend -> "周末"
                            pending -> "查询中"
                            full -> "已满"
                            available -> "可预约"
                            else -> "查询失败"
                        }
                        Column(Modifier.campusGlassChoice(enabled && !pending && available) { m.pickDay(f,day) }
                            .padding(horizontal = 16.dp,vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(dateText(day.toString(),true).takeLast(5),color = color)
                            Text(if (selected && available) "已选" else status,color = color,style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                val first = m.days[m.week.first()]
                val message = m.dateMessage.ifBlank {
                    if (value.isBlank() && first?.message?.contains("无可预约") == true) first.message else ""
                }
                if (message.isNotBlank()) Text(message,color = MaterialTheme.colorScheme.error)
            }
            f.key == "yywxsj" && m.week.isNotEmpty() && m.schedule == null && value.isBlank() -> {
                Caption("请选择预约日期")
            }
            f.key == "yywxsj" && m.schedule != null -> {
                val day = m.schedule!!
                if (day.slots.isNotEmpty()) Caption(label)
                day.slots.forEach { slot ->
                    val full = slot.value in day.full
                    val selected = (current as? JSONObject)?.first("id") == slot.value
                    Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null, enabled = enabled && !full) {
                        m.change(f,obj("id" to slot.value,"display_name" to slot.label))
                    }.heightIn(min = 48.dp),verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected, onClick = null, enabled = enabled && !full,
                            modifier = Modifier.padding(horizontal = 12.dp))
                        Text(slot.label,Modifier.weight(1f))
                        Text(if (full) "已满" else if (selected) "已选" else "可预约",
                            color = if (full) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                    }
                }
            }
            f.choice || f.date -> {
                Column(Modifier.fillMaxWidth().campusGlassChoice(enabled) {
                    if (f.choice) selecting = true else pickingDate = true
                }.padding(16.dp)) {
                    Caption(label)
                    val prompt = when {
                        !f.building -> "请先选择预约日期"
                        "所在楼栋" in f.label -> "请先选择所在园区"
                        else -> "请先选择报修区域"
                    }
                    Text(if (waiting) prompt else if (value.isEmpty()) "请选择" else if (f.date) dateText(value,f.editor != "datetimepicker") else value,
                        color = MaterialTheme.colorScheme.primary)
                }
                if (pickingDate) RepairDate(value, f.key != "yyrq" && f.editor == "datetimepicker", { pickingDate = false }) {
                    m.selectDate(f,it)
                    pickingDate = false
                }
                if (selecting || m.autoSlot == f.key) Choices(m,f) { selecting = false; m.autoSlot = "" }
                if (f.key == "yyrq" && m.dateBlocked) Text(m.dateMessage,
                    color = if (m.busy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
            else -> CampusTextField(value,{ m.change(f,it) },label,enabled,singleLine = f.editor != "textarea")
        }
        if (m.validate && m.invalid(f)) Text(
            if (f.mobile) "请输入正确的 11 位手机号" else "请填写有效的${f.label}",
            color = MaterialTheme.colorScheme.error
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Choices(m: RepairModel,f: Field,close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val fixed = remember(f) { f.fixed() }
    var choices by remember { mutableStateOf(fixed) }
    var failure by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val parent = m.values[f.parent].let {
        when {
            it !is JSONObject -> it.display()
            f.building || f.facility -> areaCode(it.first("name"), it.first("id","value"))
            else -> it.first("id")
        }
    }
    val parentLabel = m.values[f.parent].display()
    val project = if (f.facility) m.values[f.projectKey].let {
        if (it is JSONObject) it.first("name","id","value","display_name") else it.display()
    } else ""
    LaunchedEffect(query,attempt,parent,project) {
        if (fixed != null) return@LaunchedEffect
        choices = null
        failure = ""
        if (f.facility && (parent.isBlank() || project.isBlank())) {
            choices = emptyList()
            return@LaunchedEffect
        }
        if (query.isNotBlank()) delay(250)
        try {
            choices = withContext(Dispatchers.IO) { m.api.read { choices(f,query.trim(),parent,parentLabel,project) } }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            failure = when {
                e is com.campusbox.hunau.core.session.SessionExpired -> "认证已过期，请重新登录"
                e is com.campusbox.hunau.core.session.CampusException -> e.reason
                f.slot -> "预约时段查询失败"
                else -> "选项加载失败"
            }
        }
    }
    CampusGlassDialog(close) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(f.label,style = MaterialTheme.typography.titleLarge)
            if (!f.project && !f.slot && (query.isNotEmpty() || (choices?.size ?: 0) > 8 || f.building)) CampusTextField(query,{ query = it },"搜索")
            if (!f.required) TextButton({ m.change(f,""); close() }) { Text("清除选择") }
            when {
                failure.isNotEmpty() -> {
                    Text(failure)
                    CampusRefreshAction("刷新选项", { attempt++ })
                }
                choices == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                choices.isNullOrEmpty() -> Text(if (f.slot) "未获取到时段，请重新选择日期" else "没有找到匹配项",Modifier.padding(16.dp))
                else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(choices.orEmpty()) { choice ->
                        Text(choice.label,Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null) {
                            m.change(f,obj("id" to choice.value,"display_name" to choice.label))
                            close()
                        }.padding(vertical = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Attachment(m: RepairModel,file: JSONObject,field: Field?) {
    val name = file.first("upload_file_name","display_name").ifBlank { "查看图片" }
    var preview by remember(file) { mutableStateOf(false) }
    var deleting by remember(file) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ preview = true },Modifier.weight(1f)) { Text(name) }
        if (field != null) TextButton({ deleting = true }) { Text("删除") }
    }
    if (deleting && field != null) Confirm("从平台删除这张图片？",{ deleting = false }) {
        deleting = false
        m.delete(field,file)
    }
    if (preview) CampusGlassDialog( { preview = false }) {
        var attempt by remember { mutableIntStateOf(0) }
        val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,file,attempt) {
            value = null
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = m.api.read { image(file.getString("id")) }
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder,info,_ ->
                        decoder.setTargetSampleSize((maxOf(info.size.width,info.size.height) / 1600).coerceAtLeast(1))
                    }.asImageBitmap()
                }.getOrNull()
            }
        }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                bitmap?.let { Image(it,name,Modifier.fillMaxWidth().weight(1f,false)) }
                    ?: CampusRefreshAction("刷新图片", { attempt++ })
                TextButton({ preview = false }) { Text("关闭") }
            }
    }
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepairDate(value: String, withTime: Boolean, close: () -> Unit, save: (Long) -> Unit) {
    CampusDateTimePicker(timestamp(value), withTime, "选择预约时间", close, save)
}
