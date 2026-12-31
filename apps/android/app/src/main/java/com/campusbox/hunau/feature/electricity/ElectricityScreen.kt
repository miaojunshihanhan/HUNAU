package com.campusbox.hunau.feature.electricity

import com.campusbox.hunau.core.network.readRequest

import com.campusbox.hunau.core.storage.CampusLocalStore
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import com.campusbox.hunau.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.campusbox.hunau.core.session.CampusSession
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

internal class RoomStore(private val local: CampusLocalStore, private val account: String) {
    fun load() = local.room(account)?.let {
        runCatching {
            val a = JSONArray(it)
            Meter(a.getString(0), a.getString(1), a.getString(2), a.getString(3), a.getString(4))
        }.getOrNull()
    }

    fun save(r: Meter) {
        local.saveRoom(account, JSONArray(listOf(r.area,r.building,r.id,r.name,r.type)).toString())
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
                    readRequest { api.rooms(target, destination) }.singleOrNull { it.name == current.name }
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
        balance = withContext(io) { readRequest { api.balance(r) } }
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
                        if (catalog.isEmpty()) catalog = withContext(io) { readRequest { api.areas() } }
                    }
                    building.isNotEmpty() -> rooms = withContext(io) { readRequest { api.rooms(area, building) } }
                    area.isNotEmpty() -> choices = withContext(io) { readRequest { api.buildings(area) } }
                    else -> {
                        catalog = withContext(io) { readRequest { api.areas() } }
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
        val yuan = rechargeYuan(amount) ?: return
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
                catch (e: Exception) { message = "充值成功，余额刷新失败，请手动刷新核对" }
            } catch (e: CancellationException) { throw e }
            catch (e: java.io.IOException) { message = "缴费结果待确认，请核对电费余额与消费记录" }
            catch (e: Exception) { message = e.localizedMessage ?: "充值失败，请检查当前是否处于可充值时段" }
            finally { busy = false; paying = false }
        }
    }
}

@Composable
internal fun ElectricityScreen(session: CampusSession, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    val context = LocalContext.current
    val m = viewModel<ElectricityModel>(key = session.account) {
        ElectricityModel(ElectricityApi(session), RoomStore(CampusLocalStore.get(context), session.account))
    }
    PredictiveBackHandler(enabled = m.paying) { events -> events.collect {} }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)).padding(16.dp),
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
                        val source = remember(target) { MutableInteractionSource() }
                        CampusPressTarget {
                            FilterChip(selected = target == r.area, enabled = !m.busy,
                                colors = campusChoiceColors(),
                                interactionSource = source,
                                modifier = Modifier.campusButtonPress(source, FilterChipDefaults.shape),
                                onClick = { m.switchMeter(target) }, label = { Text(usage(target).orEmpty()) })
                        }
                    }
                } else usage(r.area)?.let { Text(it) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("余额", style = MaterialTheme.typography.titleMedium)
                        val value = m.balance.trim().trimStart('¥', '￥').trimStart()
                        Text(if (value.isBlank()) "—" else "¥$value", style = MaterialTheme.typography.titleLarge)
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
                    var selectedFloor by remember { mutableStateOf<Int?>(null) }
                    val labels = remember(m.choices, m.rooms) { if (roomStep) m.rooms.map { it.name } else m.choices }
                    val floors = remember(labels, roomStep) {
                        if (roomStep) {
                            labels.indices.groupBy { labels[it].firstOrNull(Char::isDigit)?.digitToInt() ?: 10 }
                                .toSortedMap().mapValues { (_, indices) ->
                                    indices.sortedWith(compareBy({ labels[it].dropWhile { c -> !c.isDigit() }
                                        .takeWhile(Char::isDigit).toLongOrNull() ?: Long.MAX_VALUE }, { labels[it] }))
                                }
                        } else mapOf(0 to labels.indices.toList())
                    }
                    val selectingFloor = roomStep && selectedFloor == null
                    if (selectingFloor) Text("选择楼层", style = MaterialTheme.typography.titleSmall)
                    else if (roomStep) TextButton(onClick = { selectedFloor = null }) {
                        Text((selectedFloor?.takeIf { it < 10 }?.let { "${it}楼" } ?: "其他宿舍") + " · 重选楼层")
                    }
                    key(selectedFloor) {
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
            if (r == null) CampusIconAction("刷新", m::refresh, !m.busy) {
                Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
            }
        }
        if (m.room != null) {
            RechargeControls(m.amount, { m.amount = it }, !m.busy, m.balance.isNotBlank()) {
                m.confirming = true
            }
            Text(
                buildAnnotatedString {
                    append("不可充值时间：")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)) {
                        append("当日23:00-次日1:00")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        OperationResult(m.message, "宿舍电费充值成功") { m.message = "" }
        Spacer(Modifier.height(clearance))
    }
    if (m.confirming) CampusGlassAlertDialog(onDismissRequest = { m.confirming = false }, title = { Text("确认充值") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${m.room?.label}")
                CampusInfoRow("充值金额", "${m.amount} 元")
                CampusInfoRow("付款来源", "校园卡余额")
            }
        },
        confirmButton = { TextButton(onClick = m::pay) { Text("确认充值") } },
        dismissButton = { TextButton(onClick = { m.confirming = false }) { Text("取消") } })
}
