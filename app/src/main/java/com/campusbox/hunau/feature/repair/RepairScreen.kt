package com.campusbox.hunau.feature.repair

import android.graphics.ImageDecoder
import android.widget.Toast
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
    val colors = MaterialTheme.colorScheme
    val folders = Folder.entries
    val position by animateFloatAsState(selected.ordinal.toFloat(), tween(200), label = "工单状态")
    Row(
        Modifier.fillMaxWidth().campusGlass(48.dp)
            .background(colors.surface.copy(alpha = .78f), CircleShape)
            .padding(4.dp).height(IntrinsicSize.Min).selectableGroup()
            .drawBehind {
                val width = size.width / folders.size
                val index = if (layoutDirection == LayoutDirection.Ltr) position else folders.lastIndex - position
                drawRoundRect(colors.primary.copy(alpha = .12f), Offset(width * index, 0f),
                    Size(width, size.height), CornerRadius(size.height / 2))
            }
    ) {
        folders.forEach { folder ->
            val active = selected == folder
            val ink by animateColorAsState(
                if (active) colors.primary else colors.onSurfaceVariant, tween(200), label = folder.title
            )
            Box(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(CircleShape)
                    .selectable(active, enabled = enabled, role = Role.Tab) { onSelect(folder) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(folder.title, color = ink, style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    textAlign = TextAlign.Center)
            }
        }
    }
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
    LaunchedEffect(m.notice) {
        if (m.notice.isNotBlank()) {
            Toast.makeText(context,m.notice,Toast.LENGTH_LONG).show()
            m.notice = ""
        }
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp).padding(bottom = clearance)) {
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
        if (m.error.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.error,Modifier.weight(1f).padding(vertical = 8.dp),color = MaterialTheme.colorScheme.error)
            if (m.retryable) TextButton(m::retry) { Text("重试") }
        }
        when {
            !m.child -> LazyColumn(Modifier.weight(1f),state = homeState,
                contentPadding = PaddingValues(vertical = 12.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { CampusHeader("后勤报修") }
                item {
                    RepairFolders(m.folder, enabled = !m.busy) { m.refresh(it) }
                }
                if (m.orders.isEmpty() && !m.busy && m.error.isBlank()) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp),contentAlignment = Alignment.Center) {
                        Text(when(m.folder) {
                            Folder.Active -> "暂无进行中的工单"
                            Folder.Finished -> "暂无已完成的工单"
                            Folder.Draft -> "暂无草稿"
                        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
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
                    .padding(horizontal = 8.dp, vertical = 8.dp),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (f.draft.isNotBlank() && f.draft != f.submit)
                        OutlinedButton({ m.submit(true) },Modifier.weight(1f),enabled = !m.busy && !m.uncertain) { Text("保存草稿") }
                    CampusActionButton("提交报修", { m.submit(false) }, Modifier.weight(1f),
                        enabled = !m.busy && !m.uncertain && !m.dateBlocked && f.submit.isNotBlank())
                }
            }
            else -> m.detail?.let { DetailPage(m,it) }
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
    Column(Modifier.fillMaxWidth().campusGlass().then(modifier).padding(18.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(o.catalog?.title ?: o.raw.first("service_catalog"),Modifier.weight(1f),style = MaterialTheme.typography.labelLarge)
            Text(o.status,color = MaterialTheme.colorScheme.primary,style = MaterialTheme.typography.labelLarge)
        }
        Text(o.title,style = MaterialTheme.typography.titleMedium,maxLines = 3,overflow = TextOverflow.Ellipsis)
        Caption(o.location)
        Caption(dateText(o.raw.first("start_time","create_time")))
    }
}

@Composable
private fun DetailPage(m: RepairModel,d: Detail) {
    val o = d.order
    var pending by remember(d) { mutableStateOf<JSONObject?>(null) }
    LazyColumn(contentPadding = PaddingValues(vertical = 12.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { RepairDetails(m,d) }
        if (d.incomplete) item { TextButton({ m.open(o) },enabled = !m.busy) { Text("部分详情加载失败，点击重试") } }
        items(d.actions) { action ->
            OutlinedButton({ pending = action },Modifier.fillMaxWidth(),enabled = !m.busy && !m.uncertain) {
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
                if (!f.readonly) OutlinedButton({ picker.launch("image/*") },enabled = enabled) { Text("添加图片") }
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
                        val pending = !m.days.containsKey(day)
                        val full = result?.soldOut == true
                        val available = result?.bookable == true
                        val selected = timestamp(value) == day
                        val color = when {
                            available -> MaterialTheme.colorScheme.primary
                            full || pending -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.error
                        }
                        val status = when {
                            pending -> "查询中"
                            full -> "已满"
                            available -> "可预约"
                            else -> "重试"
                        }
                        Column(Modifier.campusGlass(16.dp)
                            .clickable(interactionSource = null, indication = null, enabled = enabled && !pending && !full) { m.pickDay(f,day) }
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
                Column(Modifier.fillMaxWidth().campusGlass(16.dp).clickable(interactionSource = null, indication = null, enabled = enabled) {
                    if (f.choice) selecting = true else pickingDate = true
                }.padding(16.dp)) {
                    Caption(label)
                    Text(if (waiting) (if (f.building) "请先选择报修区域" else "请先选择预约日期") else if (value.isEmpty()) "请选择" else if (f.date) dateText(value,f.editor != "datetimepicker") else value,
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
                e is com.campusbox.hunau.app.SessionExpired -> "认证已过期，请重新登录"
                e is com.campusbox.hunau.app.CampusException -> e.reason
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
                failure.isNotEmpty() -> TextButton({ attempt++ }) { Text("$failure，点击重试") }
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
                    ?: TextButton({ attempt++ }) { Text("加载图片 · 点击重试") }
                TextButton({ preview = false }) { Text("关闭") }
            }
    }
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepairDate(value: String, withTime: Boolean, close: () -> Unit, save: (Long) -> Unit) {
    val zone = java.time.ZoneId.of("Asia/Shanghai")
    val initial = remember(value) { timestamp(value)?.let { java.time.Instant.ofEpochMilli(it).atZone(zone) } }
    // Material date selection represents a calendar day at UTC midnight.
    val date = rememberDatePickerState(initialSelectedDateMillis = initial?.toLocalDate()?.toEpochDay()?.times(86400000L))
    val time = rememberTimePickerState(initialHour = initial?.hour ?: 9, initialMinute = initial?.minute ?: 0, is24Hour = true)
    var clock by remember { mutableStateOf(false) }
    if (clock) {
        CampusGlassDialog(close) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("选择预约时间",style = MaterialTheme.typography.titleLarge)
                TimeInput(state = time)
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.End) {
                    TextButton({ clock = false }) { Text("上一步") }
                    TextButton({
                        val day = java.time.LocalDate.ofEpochDay(date.selectedDateMillis!! / 86400000L)
                        save(day.atTime(time.hour,time.minute).atZone(zone).toInstant().toEpochMilli())
                    }) { Text("确定") }
                }
            }
        }
    } else {
        val colors = DatePickerDefaults.colors(containerColor = Color.Transparent)
        CampusGlassDatePickerDialog(onDismissRequest = close, dismissButton = { TextButton(close) { Text("取消") } },
            confirmButton = {
                TextButton({
                    val day = java.time.LocalDate.ofEpochDay(date.selectedDateMillis!! / 86400000L)
                    if (withTime) clock = true else save(day.atStartOfDay(zone).toInstant().toEpochMilli())
                },enabled = date.selectedDateMillis != null) { Text(if (withTime) "下一步" else "确定") }
            }) {
            DatePicker(state = date,colors = colors)
        }
    }
}
