package com.campusbox.hunau.feature.leave

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.readRequest

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.IOException

internal class Draft(val types: List<Choice>, val regions: List<Choice>, val spec: FormSpec,
    val original: LeaveRecord? = null) {
    var type by mutableStateOf<Choice?>(null)
    var area by mutableStateOf<List<Choice>>(emptyList())
    var start by mutableStateOf("")
    var end by mutableStateOf("")
    var length by mutableStateOf<Pair<Int,Int>?>(null)
    var reason by mutableStateOf("")
    var file by mutableStateOf<Pair<String,RequestBody>?>(null)
    val values = mutableStateMapOf<String,String>().apply { spec.extras.forEach { put(it.name,it.initial) } }
    var contact by mutableStateOf("")
    var phone by mutableStateOf("")
    var companions by mutableStateOf("")
    var leaving by mutableStateOf(false)
    var returnsDorm by mutableStateOf(true)
    var outsideCity by mutableStateOf(false)
    var outsideProvince by mutableStateOf(false)
    var destination by mutableStateOf("")
    var notes by mutableStateOf("")

    val validPhone get() = com.campusbox.hunau.feature.mobilePattern.matches(phone.trim())
    val valid get() = !type?.id.isNullOrBlank() && contact.isNotBlank() && validPhone &&
        (!leaving || (area.lastOrNull()?.children?.isEmpty() == true && destination.isNotBlank())) &&
        start.isNotEmpty() && end > start && length != null && reason.isNotBlank() &&
        (!spec.fileRequired || file != null) && spec.extras.none { it.required && values[it.name].isNullOrBlank() }

    init {
        original?.let { row ->
            require(row.canEdit)
            fun value(vararg names: String) = names.firstNotNullOfOrNull {
                row.fields[it]?.takeIf(String::isNotBlank)
            }.orEmpty()
            fun find(nodes: List<Choice>, id: String): List<Choice> {
                for (node in nodes) {
                    if (node.id == id) return listOf(node)
                    val path = find(node.children, id)
                    if (path.isNotEmpty()) return listOf(node) + path
                }
                return emptyList()
            }
            type = types.find { it.id == value("QJLXM.DM","QJLX","LX") }
                ?: types.singleOrNull { it.label == row.type }
            fun time(raw: String) = raw.take(16).replace('T',' ').takeIf {
                runCatching { java.time.LocalDateTime.parse(it.replace(' ','T')) }.isSuccess
            }.orEmpty()
            start = time(row.start)
            end = time(row.end)
            reason = row.reason
            contact = value("LXR")
            phone = value("LXRDH")
            companions = value("TXRY")
            destination = value("LXMDD","LX_MDD","MDD")
            notes = value("LXBZ","LX_BZ")
            area = find(regions, value("LXQX.DM","LXQX","LX_QX"))
            leaving = value("LXIND","LX_IND") == "1" || destination.isNotBlank() || area.isNotEmpty()
            returnsDorm = value("HUISUSHEIND","HUISUSHE_IND") != "0"
            outsideProvince = value("CHUSHENGIND","CHUSHENG_IND") == "1"
            outsideCity = outsideProvince || value("CHUSHIIND","CHUSHI_IND") == "1"
            spec.extras.forEach { field ->
                row.fields[field.name.uppercase()]?.let { values[field.name] = it }
            }
        }
    }

    fun fields(): Map<String,String> {
        require(valid)
        val category = requireNotNull(type).id.trim()
        require(category.isNotEmpty())
        val (days, hours) = requireNotNull(length)
        fun flag(value: Boolean) = if (value) "1" else "0"
        return spec.hidden + values + mapOf(
            "operationType" to if (original == null) "Create" else "Update",
            "id" to original?.id.orEmpty(), "qjlxM.dm" to category,
            "kssj" to start, "jssj" to end, "qjsy" to reason.trim(),
            "ts" to days.toString(), "jsTs" to days.toString(),
            "hour" to hours.toString(), "jsHour" to hours.toString(),
            "lxr" to contact.trim(), "lxrdh" to phone.trim(), "txry" to companions.trim(),
            "lxInd" to flag(leaving), "huisusheInd" to flag(returnsDorm),
            "lxqx.dm" to if (leaving) area.last().id else "",
            "lxMdd" to if (leaving) destination.trim() else "",
            "lxBz" to if (leaving) notes.trim() else "",
            "chushiInd" to flag(leaving && outsideCity),
            "chushengInd" to flag(leaving && outsideCity && outsideProvince)
        )
    }
}

internal class LeaveModel(private val api: LeaveApi): ViewModel() {
    var rows by mutableStateOf(emptyList<LeaveRecord>())
    var hasLoadedList by mutableStateOf(false)
        private set
    var detail by mutableStateOf<LeaveRecord?>(null)
    var draft by mutableStateOf<Draft?>(null)
    val child get() = draft != null || detail != null
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var retry by mutableStateOf<(() -> Unit)?>(null)
    var writing by mutableStateOf(false)
        private set
    private var job: Job? = null

    init { refresh() }

    private fun <T> load(again: (() -> Unit)?, task: () -> T, repeatable: Boolean = true, done: (T) -> Unit) {
        if (busy) return
        busy = true
        error = ""
        retry = null
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { if (repeatable) readRequest { task() } else task() }
                busy = false
                done(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                busy = false
                retry = again
                error = when (e) {
                    is SessionExpired -> "学工认证已过期，请返回更多重新登录"
                    is CampusException -> e.reason.take(160)
                    is IOException -> "网络连接失败，请稍后重试"
                    else -> "无法读取请假数据，请重试"
                }
            }
        }
    }

    fun refresh(): Unit = load(::refresh, api::list) {
        rows = it
        hasLoadedList = true
    }
    fun create(): Unit = load(::create,api::form) { (types,regions,spec) -> draft = Draft(types,regions,spec) }
    fun edit() {
        val row = detail?.takeIf { it.canEdit } ?: return
        load(::edit, api::form) { (types, regions, spec) ->
            draft = Draft(types, regions, spec, row)
            detail = null
            calculate()
        }
    }

    fun open(row: LeaveRecord) {
        load({ open(row) }, { api.detail(row) }) { detail = it }
    }

    fun calculate() {
        val f = draft ?: return
        f.length = null
        error = ""
        retry = null
        if (f.start.isNotBlank() && f.end > f.start)
            load(::calculate, { api.calculate(f.start,f.end) }) { f.length = it }
    }

    fun saveImages(context: android.content.Context) {
        val row = detail ?: return
        load({ saveImages(context) }, {
            api.download(row) { body -> saveReportImages(context, body) }
        }, repeatable = false) { notice = "请假条图片已保存，请前往相册查看" }
    }

    fun download(resolver: ContentResolver) {
        val row = detail ?: return
        load({ download(resolver) }, {
            api.download(row) { body -> saveReport(resolver, body) }
        }, repeatable = false) { notice = "请假条已保存到系统下载目录" }
    }

    fun attach(resolver: ContentResolver, uri: Uri) {
        val f = draft ?: return
        load(null, {
            val name = resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "attachment"
            val mime = resolver.getType(uri).orEmpty()
            val accepts = f.spec.accept.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (accepts.isNotEmpty() && accepts.none {
                if (it.startsWith(".")) name.endsWith(it,true)
                else android.content.ClipDescription.compareMimeTypes(mime,it)
            }) throw CampusException("请选择符合要求的附件")
            val size = resolver.openAssetFileDescriptor(uri,"r")?.use { it.length }
                ?: throw CampusException("无法打开附件")
            if (size == 0L) throw CampusException("附件内容为空")
            name to object: RequestBody() {
                override fun contentType() = mime.toMediaTypeOrNull()
                override fun contentLength() = size
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    val input = resolver.openInputStream(uri) ?: throw IOException()
                    input.source().use { sink.writeAll(it) }
                }
            }
        }) { f.file = it }
    }

    fun back() {
        if (writing) return
        job?.cancel()
        busy = false
        detail = draft?.original
        draft = null
        error = ""
        retry = null
    }

    fun confirm() {
        val f = draft
        val row = detail
        if (busy || (f?.valid != true && row?.canCancel != true)) return
        val fields = f?.fields()
        val file = f?.file
        writing = true
        busy = true
        error = ""
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (fields != null) api.submit(fields,file) else api.cancel(requireNotNull(row))
                }
                notice = when {
                    f?.original != null -> "申请已重新提交"
                    f != null -> "申请已提交"
                    else -> "请假申请已删除"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Rejected) {
                error = e.reason.take(160)
                return@launch
            } catch (e: Exception) {
                notice = "操作结果未确认，请先核对申请记录，避免重复操作"
            } finally {
                writing = false
                busy = false
            }
            draft = null
            detail = null
            refresh()
        }
    }
}
