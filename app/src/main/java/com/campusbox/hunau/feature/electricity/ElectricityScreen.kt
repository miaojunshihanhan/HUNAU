package com.campusbox.hunau.feature.electricity

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import com.campusbox.hunau.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.campusbox.hunau.app.CampusSession
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import org.json.JSONArray

private val meterSuffix = Regex("""[\s（(]*(照明|空调)[）)]?\s*$""")
private fun campus(raw: String) = raw.replace(meterSuffix, "").trim().ifEmpty { raw }
private fun usage(raw: String) = meterSuffix.find(raw)?.groupValues?.get(1)

private val lightingToAc = mapOf(
    "丰泽公寓" to mapOf(
        "丰3栋A" to "丰泽3A栋",
        "丰3栋B" to "丰泽3B栋",
        "丰3栋C" to "丰泽3C栋",
        "丰4栋北" to "丰泽4北栋",
        "丰4栋南" to "丰泽4南栋",
        "丰泽5栋" to "丰泽5栋",
        "丰6栋北" to "丰泽6栋北空调",
        "丰6栋南" to "丰泽6栋南空调",
        "丰7栋北" to "丰泽7北栋",
        "丰7栋南" to "丰泽7南栋",
    ),
    "东湖公寓" to mapOf(
        "东湖1栋北" to "东湖1栋北",
        "东湖1栋南" to "东湖1栋南",
        "东湖2栋北" to "东湖2栋北",
        "东湖2栋南" to "东湖2栋南",
        "东湖3栋" to "东湖3栋",
        "东湖4栋" to "东湖4栋",
        "东湖5栋" to "东湖5栋",
        "东湖6栋" to "东湖6栋",
    ),
    "金岸公寓" to mapOf(
        "金1栋" to "金岸1栋",
        "金2栋" to "金岸2栋",
        "金3栋" to "金岸3栋",
        "金4栋" to "金岸4栋空调",
        "金5栋" to "金岸5栋空调",
        "金6栋" to "金岸6栋",
        "金7栋" to "金岸7栋空调",
        "金8栋" to "金岸8栋",
        "金9栋" to "金岸9栋",
    ),
    "芷兰公寓" to mapOf(
        "芷兰6栋" to "芷兰6栋",
        "芷兰7栋" to "芷兰7栋",
        "芷兰8栋" to "芷兰8栋",
        "芷兰9栋" to "芷兰9栋",
        "芷兰10栋" to "芷兰10栋",
        "芷兰11栋" to "芷兰11栋",
        "芷兰12栋" to "芷兰12栋",
        "芷兰13栋" to "芷兰13栋",
        "芷兰14栋" to "芷兰14栋",
        "芷兰15栋" to "芷兰15栋",
        "芷兰16栋" to "芷兰16栋",
        "芷兰17栋" to "芷兰17栋",
        "研究生公寓18栋北楼" to "芷兰18栋北楼",
        "研究生公寓18栋南楼" to "芷兰18栋南楼",
    ),
)

private fun targetBuilding(current: Meter, target: String): String? {
    val buildings = lightingToAc[campus(target)] ?: return current.building
    return when (usage(target)) {
        "空调" -> buildings[current.building]
        "照明" -> buildings.entries.singleOrNull { it.value == current.building }?.key
        else -> current.building
    }
}

internal class RoomStore(private val prefs: SharedPreferences, private val account: String) {
    fun load() = prefs.getString(account, null)?.let {
        runCatching {
            val a = JSONArray(it)
            Meter(a.getString(0), a.getString(1), a.getString(2), a.getString(3), a.getString(4))
        }.getOrNull()
    }

    fun save(r: Meter) {
        prefs.edit().putString(account, JSONArray(listOf(r.area,r.building,r.id,r.name,r.type)).toString()).apply()
    }
}

internal class ElectricityModel(private val api: ElectricityApi, private val store: RoomStore,
                               private val io: CoroutineDispatcher = Dispatchers.IO) : ViewModel() {
    var room by mutableStateOf(store.load())
        private set
    var area by mutableStateOf(room?.area.orEmpty())
    var building by mutableStateOf(room?.building.orEmpty())
    var choices by mutableStateOf(emptyList<String>())
    var rooms by mutableStateOf(emptyList<Meter>())
    var balance by mutableStateOf("")
    var amount by mutableStateOf("")
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    var paying by mutableStateOf(false)
    var confirming by mutableStateOf(false)
    var catalog by mutableStateOf(emptyList<String>())
        private set

    fun selectCampus(name: String) {
        val variants = catalog.filter { campus(it) == name }
        select(variants.firstOrNull { usage(it) == "照明" } ?: variants.first())
    }

    fun switchMeter(target: String) {
        val current = room ?: return
        if (busy || confirming || target == current.area || target !in catalog || campus(target) != campus(current.area)) return
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                val next = withContext(io) {
                    val destination = targetBuilding(current, target)
                        ?: error("该楼栋没有对应的${usage(target)}电表")
                    api.rooms(target, destination).singleOrNull { it.name == current.name }
                        ?: error("未找到该宿舍对应的电表")
                }
                readBalance(next)
                room = next
                area = next.area
                building = next.building
                amount = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.localizedMessage ?: "切换失败" }
            finally { busy = false }
        }
    }

    init { refresh() }

    fun select(a: String, b: String = "", r: Meter? = null) {
        if (busy) return
        area = a
        building = b
        room = r
        choices = emptyList()
        rooms = emptyList()
        balance = ""
        amount = ""
        refresh()
    }

    private suspend fun readBalance(r: Meter) {
        balance = withContext(io) { api.balance(r) }
        store.save(r)
    }

    fun refresh() {
        if (busy) return
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                val r = room
                when {
                    r != null -> {
                        readBalance(r)
                        if (catalog.isEmpty()) catalog = withContext(io) { api.areas() }
                    }
                    building.isNotEmpty() -> rooms = withContext(io) { api.rooms(area, building) }
                    area.isNotEmpty() -> choices = withContext(io) { api.buildings(area) }
                    else -> {
                        catalog = withContext(io) { api.areas() }
                        choices = catalog.map(::campus).distinct()
                    }
                }
                if (r == null && rooms.isEmpty() && choices.isEmpty()) message = "暂无可选项"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.localizedMessage ?: "查询失败" }
            finally { busy = false }
        }
    }

    fun pay() {
        val r = room ?: return
        val yuan = amount.toIntOrNull() ?: return
        if (!confirming || busy || yuan <= 0) return
        confirming = false
        paying = true
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                withContext(io) { api.recharge(r, yuan) }
                amount = ""
                balance = ""
                message = "充值成功"
                try { readBalance(r) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message = "充值成功，余额刷新失败，请手动刷新" }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.localizedMessage ?: "充值结果待核实，请刷新余额" }
            finally { busy = false; paying = false }
        }
    }
}

@Composable
internal fun ElectricityScreen(session: CampusSession, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    val context = LocalContext.current
    val m = viewModel<ElectricityModel>(key = session.account) {
        ElectricityModel(ElectricityApi(session), RoomStore(context.getSharedPreferences("electricity_rooms", 0), session.account))
    }
    BackHandler(enabled = m.paying) {}
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showBack) CampusBackButton { if (!m.paying) back() }
        CampusHeader("宿舍电费")
        Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp)) {
            val r = m.room
            Text(listOf(campus(m.area), m.building, r?.name.orEmpty()).filter(String::isNotBlank).joinToString(" · ").ifBlank { "选择园区" },
                style = MaterialTheme.typography.titleMedium)
            if (r != null) {
                val variants = m.catalog.filter { campus(it) == campus(r.area) && usage(it) != null }.distinct()
                if (variants.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    variants.forEach { target ->
                        FilterChip(selected = target == r.area, enabled = !m.busy,
                            onClick = { m.switchMeter(target) }, label = { Text(usage(target).orEmpty()) })
                    }
                } else usage(r.area)?.let { Text(it) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("余额", style = MaterialTheme.typography.headlineMedium)
                        val value = m.balance.trim().trimStart('¥', '￥').trimStart()
                        Text(if (value.isBlank()) "—" else "¥$value", style = MaterialTheme.typography.headlineLarge)
                    }
                    Column {
                        CampusIconAction("刷新余额", m::refresh, !m.busy) {
                            Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                        }
                        CampusIconAction("更换宿舍", { m.select("") }, !m.busy) {
                            Icon(painterResource(R.drawable.ic_change_dorm), null, Modifier.size(24.dp))
                        }
                    }
                }
            } else {
                if (m.area.isNotEmpty()) TextButton(enabled = !m.busy, onClick = { m.select("") }) { Text("重选园区") }
                if (m.building.isNotEmpty()) TextButton(enabled = !m.busy, onClick = { m.select(m.area) }) { Text("重选楼栋") }
                key(m.area, m.building) {
                    val roomStep = m.building.isNotEmpty()
                    val stage = if (roomStep) "房号" else if (m.area.isNotEmpty()) "楼栋" else "园区"
                    var query by remember { mutableStateOf("") }
                    var selectedFloor by remember { mutableStateOf<Int?>(null) }
                    val labels = remember(m.choices, m.rooms) { if (roomStep) m.rooms.map { it.name } else m.choices }
                    val matches = remember(labels, query) { labels.indices.filter { labels[it].contains(query.trim(), true) } }
                    val floors = remember(matches, labels, roomStep) {
                        if (roomStep) {
                            matches.groupBy { labels[it].firstOrNull(Char::isDigit)?.digitToInt() ?: 10 }
                                .toSortedMap().mapValues { (_, indices) ->
                                    indices.sortedWith(compareBy({ labels[it].dropWhile { c -> !c.isDigit() }
                                        .takeWhile(Char::isDigit).toLongOrNull() ?: Long.MAX_VALUE }, { labels[it] }))
                                }
                        } else mapOf(0 to matches)
                    }
                    val selectingFloor = roomStep && selectedFloor == null
                    if (selectingFloor) Text("选择楼层", style = MaterialTheme.typography.titleSmall)
                    else {
                        if (roomStep) TextButton(onClick = { selectedFloor = null; query = "" }) {
                            Text((selectedFloor?.takeIf { it < 10 }?.let { "${it}楼" } ?: "其他宿舍") + " · 重选楼层")
                        }
                        CampusTextField(query, { query = it }, "搜索" + stage)
                    }
                    if (query.isNotBlank() && (if (roomStep) floors[selectedFloor].isNullOrEmpty() else matches.isEmpty())) Text("没有匹配的" + stage)
                    key(query, selectedFloor) {
                        LazyVerticalGrid(GridCells.Adaptive(if (roomStep) 76.dp else 104.dp),
                            Modifier.fillMaxWidth().heightIn(max = 288.dp)) {
                            floors.forEach { (floor, indices) ->
                                if (selectingFloor) {
                                    item { TextButton(onClick = { selectedFloor = floor }) {
                                        Text(if (floor == 10) "其他宿舍" else "${floor}楼")
                                    } }
                                    return@forEach
                                }
                                if (roomStep && floor != selectedFloor) return@forEach
                                items(indices.size) { index ->
                                val i = indices[index]
                                TextButton(enabled = !m.busy, onClick = {
                                    when {
                                        roomStep -> m.select(m.area, m.building, m.rooms[i])
                                        m.area.isEmpty() -> m.selectCampus(labels[i])
                                        else -> m.select(m.area, labels[i])
                                    }
                                }) { Text(labels[i]) }
                                }
                            }
                        }
                    }
                }
            }
            if (r == null) TextButton(enabled = !m.busy, onClick = m::refresh) { Text("刷新") }
        }
        if (m.room != null) {
            CampusTextField(m.amount, { m.amount = it }, "充值金额（整元）", enabled = !m.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Button(onClick = { m.confirming = true }, enabled = !m.busy && m.balance.isNotBlank() && (m.amount.toIntOrNull() ?: 0) > 0,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32), contentColor = Color.White)) { Text("充值") }
        }
        if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (m.message.isNotEmpty()) Text(m.message)
        Spacer(Modifier.height(clearance))
    }
    if (m.confirming) AlertDialog(onDismissRequest = { m.confirming = false }, title = { Text("确认充值") },
        text = { Text("${m.room?.label}\n充值金额：${m.amount} 元\n付款来源：校园卡余额") },
        confirmButton = { TextButton(onClick = m::pay) { Text("确认充值") } },
        dismissButton = { TextButton(onClick = { m.confirming = false }) { Text("取消") } })
}
