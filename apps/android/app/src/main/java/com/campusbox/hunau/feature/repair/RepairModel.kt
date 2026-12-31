package com.campusbox.hunau.feature.repair

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.readRequest

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONObject

internal class RepairModel(val api: RepairApi) : ViewModel() {
    var folder by mutableStateOf(Folder.Active)
    var orders by mutableStateOf(emptyList<Order>())
    var more by mutableStateOf(false)
    private var page = 0
    var busy by mutableStateOf(false)
    var writing by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var child by mutableStateOf(false)
    var detail by mutableStateOf<Detail?>(null)
    var form by mutableStateOf<Form?>(null)
    var dirty by mutableStateOf(false)
    var leaving by mutableStateOf(false)
    var autoSlot by mutableStateOf("")
    var dateMessage by mutableStateOf("")
    var schedule by mutableStateOf<Availability?>(null)
    val dateBlocked get() = dateMessage.isNotEmpty()
    var validate by mutableStateOf(false)
    var uncertain by mutableStateOf(false)
    val values = mutableStateMapOf<String,Any>()
    val files = mutableStateMapOf<String,List<JSONObject>>()
    val days = mutableStateMapOf<Long,Availability?>()
    var week by mutableStateOf(emptyList<Long>())
    private var loadingWeek: Job? = null
    private val fetched = mutableMapOf<Long,Long>()

    private fun loadWeek(current: Form, only: Long? = null) {
        val slot = current.fields.find { it.key == "yywxsj" } ?: return
        val snapshot = values.toMap()
        loadingWeek?.cancel()
        week = bookingWeek()
        if (only != null) days.remove(only)
        loadingWeek = viewModelScope.launch {
            for (day in listOfNotNull(only) + week.filter { it != only }) {
                if (isBookingWeekend(day) || days.containsKey(day)) continue
                val result = try {
                    withContext(Dispatchers.IO) {
                        readRequest { api.read { schedule(current,snapshot + ("yyrq" to day),slot) } }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                ensureActive()
                days[day] = result
                fetched[day] = System.currentTimeMillis()
                delay(150)
            }
        }
    }

    fun refreshWeek() {
        val current = form ?: return
        days.clear()
        fetched.clear()
        values["yyrq"] = ""
        values["yywxsj"] = ""
        schedule = null
        dateMessage = ""
        loadWeek(current)
    }

    fun pickDay(field: Field, day: Long) {
        if (isBookingWeekend(day)) return
        val current = form ?: return
        val cached = days[day]
        if (cached == null || !cached.bookable || System.currentTimeMillis() - (fetched[day] ?: 0L) > 60000L) {
            loadWeek(current,day)
            return
        }
        if (!cached.bookable || busy) return
        change(field,day)
        schedule = cached
        dateMessage = ""
    }

    private var retryRead: (() -> Unit)? = null
    private var job: Job? = null

    init { refresh() }
    override fun onCleared() { api.close() }

    private fun <T> runTask(write: Boolean = false, task: RepairApi.() -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        writing = write
        error = ""
        retryRead = if (write) null else ({ runTask(false,task,done) })
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { if (write) api.task() else readRequest { api.read(task) } }
                busy = false
                writing = false
                retryRead = null
                done(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                busy = false
                writing = false
                if (dateMessage == "正在校验预约日期…") dateMessage = "预约日期校验失败，请重试或重新选择日期"
                error = when {
                    e is SessionExpired -> "认证已过期，请返回更多重新登录"
                    e is CampusException -> e.reason
                    write -> {
                        uncertain = true
                        "操作结果未知，请返回列表刷新确认，避免重复提交"
                    }
                    else -> "未能加载报修信息，请检查网络后重试"
                }
            }
        }
    }
    fun retry() { retryRead?.invoke() }
    val retryable get() = retryRead != null && !busy
    fun refresh(target: Folder = folder, append: Boolean = false) {
        if (busy) return
        if (!append) {
            folder = target
            orders = emptyList()
            page = 0
            more = false
        }
        val next = page + 1
        runTask(task = { orders(target,next) }) {
            orders = (orders + it).distinctBy(Order::id)
            page = next
            more = it.size == 10
        }
    }
    fun open(order: Order) {
        if (busy) return
        if (folder == Folder.Draft) {
            val c = order.catalog ?: return show("未能识别草稿类型")
            edit(c,order)
        } else {
            child = true
            runTask(task = { detail(order) }) { detail = it }
        }
    }
    fun edit(c: Catalog, draft: Order? = null) {
        if (busy) return
        child = true
        runTask(task = {
            val f = form(c,draft)
            f to f.fields.filter { it.upload && draft != null }.associate { it.key to files(f.id,it.key) }
        }) { (f,attachments) ->
            files.putAll(attachments)
            f.fields.forEach { field ->
                val value = f.initial.opt(field.key).takeUnless { it == JSONObject.NULL } ?: field.meta.opt("defaultValue")
                if (value != null && value != JSONObject.NULL) values[field.key] = value
                if (field.upload) values[field.key] = files[field.key].orEmpty().size
            }
            form = f
            if (f.catalog == catalogs.first() && f.fields.any { it.key == "yyrq" && !it.hidden }) loadWeek(f)
        }
    }
    fun change(field: Field, value: Any) {

        values[field.key] = value
        dirty = true
        form?.fields?.filter {
            it.parent == field.key || (it.facility && it.projectKey == field.key)
        }?.forEach { values[it.key] = "" }
    }
    fun selectDate(field: Field, date: Long) {
        val current = form ?: return
        change(field,date)
        val slot = current.fields.find { it.slot && it.parent == field.key && !it.hidden && !it.readonly }
        if (field.key != "yyrq") {
            autoSlot = slot?.key.orEmpty()
            return
        }
        autoSlot = ""
        schedule = null
        dateMessage = "正在校验预约日期…"
        val snapshot = values.toMap()
        runTask(task = {
            schedule(current,snapshot,slot)
        }) { result ->
            schedule = result
            dateMessage = result.message
            if (dateMessage.isNotBlank()) show(dateMessage)
        }
    }
    fun invalid(f: Field): Boolean {
        val text = values[f.key].display()
        if (f.key == "yyrq" && dateBlocked) return true
        if (f.key == "yywxsj" && schedule != null) {
            val selected = (values[f.key] as? JSONObject)?.first("id") ?: text
            return schedule!!.slots.none { it.value == selected && selected !in schedule!!.full }
        }
        return !f.hidden && ((f.required && (if (f.upload) files[f.key].isNullOrEmpty() else text.isBlank())) ||
            (f.mobile && text.isNotEmpty() && !validRepairMobile(text)) ||
            (f.date && text.isNotEmpty() && timestamp(text) == null))
    }
    fun submit(draft: Boolean) {
        if (busy || uncertain) return
        val f = form ?: return
        leaving = false
        validate = !draft
        if (validate && f.fields.any(::invalid)) return show("请检查" + f.fields.first(::invalid).label)
        if (!draft && week.isNotEmpty()) {
            val snapshot = values.toMap()
            val day = timestamp(snapshot["yyrq"].display()) ?: return show("请选择预约日期")
            if (isBookingWeekend(day)) return show("周末不可预约，请选择工作日")
            val selected = (snapshot["yywxsj"] as? JSONObject)?.first("id","name") ?: snapshot["yywxsj"].display()
            if (selected.isBlank()) return show("请选择预约时段")
            val slot = f.fields.first { it.key == "yywxsj" }
            runTask(task = { schedule(f,snapshot,slot) }) { latest ->
                days[day] = latest
                fetched[day] = System.currentTimeMillis()
                schedule = latest
                dateMessage = latest.message
                if (!latest.accepts(selected)) {
                    values["yywxsj"] = ""
                    show(latest.message.ifBlank { "所选时段已满，请重新选择" })
                } else {
                    val request = f.params(snapshot,false)
                    runTask(true,{ execute(request) }) { finish(Folder.Active,"已提交报修") }
                }
            }
            return
        }
        val params = f.params(values.toMap(),draft)
        runTask(true,{ execute(params) }) {
            finish(if (draft) Folder.Draft else Folder.Active, if (draft) "已保存草稿" else "已提交报修")
        }
    }
    fun act(action: JSONObject) {
        if (busy || uncertain) return
        val d = detail ?: return
        if (action !in d.actions) return
        runTask(true,{ act(d.order,action) }) { finish(folder,"工单已更新") }
    }
    fun upload(field: Field, resolver: ContentResolver, uri: Uri) {
        val f = form ?: return
        runTask(true,{
            val mime = resolver.getType(uri).orEmpty()
            if (!mime.startsWith("image/")) throw CampusException("请选择图片")
            val bytes = resolver.openInputStream(uri)?.use { it.imageBytes() } ?: throw CampusException("无法读取图片")
            upload(f,field.key,bytes,mime)
        }) { updateFiles(field,files[field.key].orEmpty() + it) }
    }
    fun delete(field: Field, file: JSONObject) {
        runTask(true,{ delete(file.getString("id")) }) { updateFiles(field,files[field.key].orEmpty() - file) }
    }
    private fun updateFiles(field: Field, list: List<JSONObject>) {
        files[field.key] = list
        change(field,list.size)
    }
    fun back() {
        if (writing) return
        if (dirty && !uncertain) leaving = true else finish(folder,"")
    }
    fun discard() = finish(folder,"")
    private fun finish(target: Folder, message: String) {
        if (busy) job?.cancel()
        busy = false
        loadingWeek?.cancel()
        week = emptyList()
        days.clear()
        fetched.clear()
        child = false
        leaving = false
        detail = null
        form = null
        dirty = false
        validate = false
        autoSlot = ""
        dateMessage = ""
        schedule = null
        values.clear()
        files.clear()
        error = ""
        retryRead = null
        if (message.isNotEmpty() || uncertain) refresh(target)
        uncertain = false
        show(message)
    }
    private fun show(message: String) { notice = message }
}
