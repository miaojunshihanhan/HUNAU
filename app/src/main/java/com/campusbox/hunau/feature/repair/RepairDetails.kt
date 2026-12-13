package com.campusbox.hunau.feature.repair

import android.graphics.ImageDecoder
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campusbox.hunau.ui.campusGlass
import kotlinx.coroutines.*
import org.json.JSONObject
import java.nio.ByteBuffer

private enum class Tone(val light: Long,val dark: Long) {
    Blue(0xff1555a3,0xff99caff), Teal(0xff00685f,0xff73e0ce), Orange(0xff9b4100,0xffffb780),
    Green(0xff156635,0xff89e6a3), Amber(0xff835600,0xffffd073), Red(0xffae2424,0xffffa59d),
    Gray(0xff525e66,0xffc3cbd4);
    @Composable fun ink() = Color(if (MaterialTheme.colorScheme.surface.luminance() < .45f) dark else light)
}
private fun statusTone(s: String) = when {
    Regex("撤销|取消|退回").containsMatchIn(s) -> Tone.Red
    Regex("完成|办结|关闭|结束").containsMatchIn(s) -> Tone.Green
    Regex("待|等待").containsMatchIn(s) -> Tone.Amber
    else -> Tone.Blue
}

internal val fileLink = Regex("""<<[^>]*?[/]file/download[^>]*?[?&]id=([A-Za-z0-9_.-]+)[^>]*>>""")
internal fun cleanLog(text: String) = text.replace(fileLink,"").replace("$$","").trim()

private data class Media(val id: String,val name: String,val group: String,val sensitive: Boolean) {
    val image = !name.contains('.') || name.substringAfterLast('.').lowercase() in
        setOf("jpg","jpeg","png","webp","gif","bmp","heic","heif","avif")
}
private fun media(d: Detail, logs: List<JSONObject>): List<Media> {
    val byId = linkedMapOf<String,Media>()
    fun add(file: JSONObject, origin: String) {
        val id = file.first("id","file_id")
        if (id.isBlank()) return
        val key = file.first("_field")
        val name = file.first("upload_file_name","file_name","display_name","name")
        val label = file.first("_label")
        val privateFile = key == "zjsmj" || Regex("证件|身份证|学生证|教工卡|扫描件").containsMatchIn(label + name)
        val group = when {
            key in listOf("wxtp","cltp","wxjg_tp") || Regex("维修结果|维修后|处理结果|完工").containsMatchIn(label) -> "维修"
            key == "scwttp" || Regex("问题图片|故障图片|报修图片").containsMatchIn(label) -> "报修"
            else -> origin
        }
        val old = byId[id]
        byId[id] = Media(id,name.ifBlank { old?.name.orEmpty() },
            old?.group?.takeUnless { it == "相关" } ?: group,privateFile || old?.sensitive == true)
    }
    d.files.forEach { add(it,"相关") }
    logs.forEachIndexed { i,log ->
        log.opt("attachments").rows().forEach { add(it,"log$i") }
        val text = log.first("description")
        fileLink.findAll(text).forEach { match ->
            val filename = text.substring(0,match.range.first).substringAfterLast("$$\"","").substringBefore('"')
            add(obj("id" to match.groupValues[1],"name" to filename),"log$i")
        }
    }
    return byId.values.toList()
}

@Composable
private fun Section(title: String,content: @Composable ColumnScope.() -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title,style = MaterialTheme.typography.titleMedium,fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Line(label: String,value: String,tone: Tone? = null,long: Boolean = false) {
    if (value.isBlank()) return
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    if (long) {
        Text(label,style = MaterialTheme.typography.labelLarge,color = labelColor)
        Text(value)
    } else Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label,Modifier.weight(.35f),color = labelColor,style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(.65f),contentAlignment = Alignment.CenterEnd) {
            SelectionContainer {
                Text(value,textAlign = TextAlign.End,color = tone?.ink() ?: MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (tone != null) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun RepairDetails(m: RepairModel,d: Detail) {
    val o = d.order
    val r = o.raw
    fun field(pattern: String,vararg keys: String) = r.first(*keys).ifBlank {
        d.fields.firstNotNullOfOrNull {
            if (Regex(pattern).containsMatchIn(it.label) && !it.upload) r.first(it.key).ifBlank { null } else null
        }.orEmpty()
    }
    val creator = r.first("create_user")
    val applicant = r.first("apply_user","xm")
    val handler = r.first("actual_handler","handler")
    val department = r.first("actual_handler_department","handler_department")
    val logs = remember(d) { d.logs.sortedByDescending { timestamp(it.first("create_time","modify_time")) } }
    val all = remember(d) { media(d,logs) }
    var preview by remember(d) { mutableStateOf<Media?>(null) }
    @Composable fun photos(group: String) {
        val files = all.filter { it.group == group }
        files.filterNot { it.image }.forEach { Text(it.name) }
        files.filter { it.image }.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { file ->
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant).clickable { preview = file },
                        contentAlignment = Alignment.Center) {
                        if (file.sensitive) Text("证件图片",style = MaterialTheme.typography.labelMedium)
                        else Picture(m,file,false)
                    }
                }
                repeat(3-row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp),verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            Text(o.catalog?.title ?: r.first("service_catalog"),Modifier.weight(1f),color = MaterialTheme.colorScheme.primary)
            Text(o.status,color = statusTone(o.status).ink(),fontWeight = FontWeight.Bold)
        }
        Text(o.title,style = MaterialTheme.typography.titleLarge)
        Section("工单基本信息") {
            Line("工单编号",r.first("code").ifBlank { o.id })
            Line("创建人",creator,Tone.Blue)
            Line("处理人",r.first("handler").ifBlank { handler },Tone.Orange)
            Line("处理部门",r.first("handler_department").ifBlank { department })
            Line("创建时间",dateText(r.first("create_time")))
            Line("受理时间",dateText(field("受理时间","slshj","accept_time")))
            Line("完成时间",dateText(r.first("complete_time")))
            Line("关闭时间",dateText(r.first("close_time")))
            Line("优先级",r.first("priority_group"))
        }
        Section("预约时间") {
            val date = field("预约日期|预约时间","yyrq","appointment_date")
            val period = field("预约时段|预约时间段","yysd","appointment_period")
            val note = field("预约说明|预约备注","yysm","appointment_note")
            if (date.isBlank() && period.isBlank() && note.isBlank()) Text("暂无预约信息")
            Line("预约日期",dateText(date,dateText(date).endsWith(" 00:00")))
            Line("预约时段",period)
            Line("预约说明",note,long = true)
        }
        Section("报修人信息") {
            val phone = r.first("lxfs","phone")
            val unit = r.first("apply_department")
            if (listOf(applicant,phone,unit,r.first("xgh")).all { it.isBlank() }) Text("暂无报修人信息")
            Line("报修人",applicant,Tone.Teal)
            Line("学工号",r.first("xgh"))
            Line("所属部门",unit)
            Line("联系电话",phone)
        }
        Section("报修信息") {
            val category = field("故障分类|故障类型|报修分类","fault_type","classify")
            val location = o.location.ifBlank { field("地点|地址|位置") }
            val type = r.first("type","service_catalog")
            if (listOf(category,location,type,o.description,r.first("bchshm")).all { it.isBlank() } && all.none { it.group == "报修" }) Text("暂无报修信息")
            Line("报修类型",type)
            Line("故障分类",category)
            Line("具体地点",location)
            Line("问题描述",o.description,long = true)
            Line("补充说明",r.first("bchshm"),long = true)
            photos("报修")
        }
        Section("维修结果信息") {
            val result = field("处理结果|维修结果","chljg")
            val time = dateText(r.first("complete_time"))
            if (result.isBlank() && time.isBlank() && all.none { it.group == "维修" }) Text("暂无维修结果")
            Line("维修人员",r.first("actual_handler"),Tone.Orange)
            Line("维修部门",r.first("actual_handler_department"))
            Line("处理结果",result,long = true)
            Line("完成时间",time)
            photos("维修")
        }
        Section("评价信息") {
            val score = r.first("score").toDoubleOrNull()?.takeIf { it.isFinite() }
            val comment = r.first("user_response")
            val time = field("评价时间","evaluate_time","evaluation_time","pjshj")
            val kind = field("评价类型","evaluation_type","evaluate_type")
            if (score == null && comment.isBlank() && time.isBlank() && kind.isBlank()) Text("暂未评价")
            if (score != null) {
                val stars = if (score in 0.0..5.0) "★".repeat(score.toInt()) + "☆".repeat(5-score.toInt()) else ""
                Line("评分","$stars  $score",Tone.Amber)
            }
            Line("评价类型",kind)
            Line("评价时间",dateText(time))
            Line("评价内容",comment,long = true)
        }
        if (all.any { it.group == "相关" }) Section("相关附件") { photos("相关") }
        Section("处理进度") {
            if (logs.isEmpty()) Text("暂无处理记录")
            Column {
                logs.forEachIndexed { i,log ->
                    val actor = log.first("create_user","modify_user")
                    val (role,tone) = when (actor) {
                        "", "系统" -> "系统记录" to Tone.Gray
                        handler -> "处理人" to Tone.Orange
                        applicant -> "报修人" to Tone.Teal
                        creator -> "创建人" to Tone.Blue
                        else -> "操作人" to Tone.Gray
                    }
                    val body = cleanLog(log.first("description"))
                    val action = log.first("action_name","action","node_name").ifBlank {
                        Regex("维修完成|受理工单|提交报修|上传附件|撤销报修|派单|评价").find(body)?.value ?: "处理记录"
                    }
                    val dot = statusTone(action).ink()
                    val stroke = MaterialTheme.colorScheme.outlineVariant
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        Canvas(Modifier.width(22.dp).fillMaxHeight()) {
                            val center = Offset(6.dp.toPx(),12.dp.toPx())
                            if (i > 0) drawLine(stroke,Offset(center.x,0f),center,2.dp.toPx())
                            if (i < logs.lastIndex) drawLine(stroke,center,Offset(center.x,size.height),2.dp.toPx())
                            drawCircle(dot,(if (i == 0) 6 else 4).dp.toPx(),center)
                        }
                        Column(Modifier.weight(1f).padding(bottom = 18.dp),verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(action,fontWeight = FontWeight.Bold,color = if (i == 0) dot else MaterialTheme.colorScheme.onSurface)
                                Text(dateText(log.first("create_time","modify_time")),style = MaterialTheme.typography.labelMedium)
                            }
                            Text(listOf(role,actor,log.first("create_department","department")).filter { it.isNotBlank() }.joinToString("  "),
                                color = tone.ink(),fontWeight = FontWeight.SemiBold,style = MaterialTheme.typography.bodyMedium)
                            if (body != action && body.isNotBlank()) Text(body)
                            photos("log$i")
                        }
                    }
                }
            }
        }
    }
    preview?.let { selected ->
        val images = all.filter { it.image && (!it.sensitive || it == selected) }
        Dialog(onDismissRequest = { preview = null },properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val pager = rememberPagerState(initialPage = images.indexOf(selected)) { images.size }
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                HorizontalPager(pager,Modifier.weight(1f)) { page -> Picture(m,images[page],true) }
                TextButton({ preview = null },Modifier.fillMaxWidth()) {
                    Text("${pager.currentPage+1} / ${images.size}    关闭",color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun Picture(m: RepairModel,file: Media,full: Boolean) {
    var attempt by remember(file) { mutableIntStateOf(0) }
    var failed by remember(file) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null,file,attempt) {
        failed = false
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = m.api.read { image(file.id) }
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder,info,_ ->
                    val limit = if (full) 2048 else 320
                    decoder.setTargetSampleSize(((maxOf(info.size.width,info.size.height)+limit-1)/limit).coerceAtLeast(1))
                }.asImageBitmap()
            }.getOrNull()
        }
        failed = value == null
    }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().clip(androidx.compose.ui.graphics.RectangleShape),contentAlignment = Alignment.Center) {
        val img = bitmap
        if (img != null) {
            val gestures = if (!full) Modifier else Modifier.pointerInput(file) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f,5f)
                            val pan = offset + event.calculatePan()
                            val x = size.width*(scale-1)/2
                            val y = size.height*(scale-1)/2
                            offset = Offset(pan.x.coerceIn(-x,x),pan.y.coerceIn(-y,y))
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            Image(img,file.name.ifBlank { "附件图片" },Modifier.fillMaxSize().then(gestures).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },contentScale = if (full) ContentScale.Fit else ContentScale.Crop)
        } else if (failed) TextButton({ attempt++ }) { Text("重试",color = if (full) Color.White else MaterialTheme.colorScheme.primary) }
        else CircularProgressIndicator(Modifier.size(24.dp))
    }
}
