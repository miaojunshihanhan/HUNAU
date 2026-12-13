package com.campusbox.hunau.feature.payment

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import com.campusbox.hunau.R
import com.campusbox.hunau.app.*
import com.campusbox.hunau.feature.electricity.CardPayClient
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import okhttp3.Request
import org.json.*
import java.time.LocalDate


internal fun parseTrades(data: Any?): List<Trade> {
    val rows = when (data) {
        is JSONArray -> data
        is JSONObject -> data.keys().asSequence().mapNotNull { data.optJSONArray(it) }.firstOrNull()
        else -> null
    } ?: return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        fun field(vararg names: String) = names.firstNotNullOfOrNull {
            if (row.isNull(it)) null else row.optString(it).takeIf(String::isNotBlank)
        }.orEmpty()
        Trade(field("mername", "mercname", "merchantName"), field("txamt", "amount"),
            field("txdate", "paytime", "time"), field("tradeType", "tradetype", "type", "txtype"))
    }
}

private fun query(session: CampusSession, begin: String, end: String): List<Trade> {
    val client = CardPayClient(session)
    val page = client.url("/selftrade/openQueryCardSelfTrade")
        .addQueryParameter("displayflag", "1").addQueryParameter("id", "4").build()
    appHttpClientBuilder().cookieJar(session).build().newCall(Request.Builder().url(page).build())
        .execute().close()
    val fields = JSONObject().put("beginDate", begin).put("endDate", end)
        .put("tradeType", "-1").put("openid", client.openId)
    val response = client.post("/selftrade/queryCardSelfTradeList", fields, page) as? JSONObject
        ?: throw CampusException("校园卡服务响应异常")
    if (!response.optBoolean("success")) {
        throw CampusException(response.optString("message").ifBlank { response.optString("msg").ifBlank { "查询失败" } })
    }
    return parseTrades(response.opt("resultData"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionsScreen(session: CampusSession, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    val today = LocalDate.now()
    var begin by rememberSaveable { mutableStateOf(today.minusDays(6).toString()) }
    var end by rememberSaveable { mutableStateOf(today.toString()) }
    var type by rememberSaveable { mutableStateOf("-1") }
    var refresh by remember { mutableIntStateOf(0) }
    var pickingStart by remember { mutableStateOf<Boolean?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val result by key(session, begin, end, refresh) {
        produceState<Result<TradeStats>?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching { query(session, begin, end) }.recoverCatching { failure ->
                    ensureActive()
                    val expired = listOf("openid无效", "页面丢失", "未登录", "会话过期", "资源受限", "响应异常")
                    if (failure !is JSONException && expired.none { failure.message.orEmpty().contains(it) }) throw failure
                    query(session, begin, end)
                }.mapCatching { TradeStats(it, begin, end) }
            }
        }
    }
    val stats = result?.getOrNull()
    val rows = stats?.records(type)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, clearance + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showBack) item { CampusBackButton { back() } }
        item { CampusHeader("消费记录") }
        item {
            Column(Modifier.fillMaxWidth().campusGlass().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ pickingStart = true }, Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) { Text(begin) }
                    Text("至")
                    TextButton({ pickingStart = false }, Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) { Text(end) }
                    CampusIconAction("刷新记录", { refresh++ }, result != null) {
                        Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                    }
                }
                remember { types.entries.chunked(4) }.forEach { options ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEach { (id, name) ->
                            Surface(
                                selected = type == id, onClick = { type = id },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                shape = MaterialTheme.shapes.small,
                                color = if (type == id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(name, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        if (stats != null) item {
            TradeSummary(stats, type, expanded, { expanded = !expanded }) { type = it }
        }
        item {
            when {
                result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                rows == null -> {
                    Text((result?.exceptionOrNull() as? CampusException)?.message ?: "查询失败，请检查网络或重新登录")
                    TextButton({ refresh++ }) { Text("重新查询") }
                }
                rows.isEmpty() -> Text("所选日期内暂无相关记录")
                else -> Text("${labelFor(type)} · ${rows.size} 笔", style = MaterialTheme.typography.labelLarge)
            }
        }
        items(rows.orEmpty()) { trade ->
            Row(Modifier.fillMaxWidth().campusGlass().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(trade.merchant.ifBlank { "校园卡交易" }, style = MaterialTheme.typography.titleMedium)
                    val label = if (type in categories) labelFor(type) else if (trade.type == "1") "消费"
                        else labelFor(trade.type).takeIf { it.isNotBlank() }
                    Text(listOfNotNull(label, trade.time.takeIf(String::isNotBlank)).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(trade.amount.ifBlank { "—" }, style = MaterialTheme.typography.titleLarge)
            }
        }
    }
    pickingStart?.let { start ->
        val day = 86400000L
        val picker = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(if (start) begin else end).toEpochDay() * day)
        val date = picker.selectedDateMillis?.let { LocalDate.ofEpochDay(it / day) }
        val transparent = androidx.compose.ui.graphics.Color.Transparent
        DatePickerDialog(modifier = Modifier.campusGlass(28.dp),
            colors = DatePickerDefaults.colors(containerColor = transparent), onDismissRequest = { pickingStart = null }, confirmButton = {
            TextButton(enabled = date != null && date <= today, onClick = {
                val selected = date.toString()
                if (start || selected < begin) begin = selected
                if (!start || selected > end) end = selected
                pickingStart = null
            }) { Text("确定") }
        }, dismissButton = { TextButton({ pickingStart = null }) { Text("取消") } }) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("今天" to today, "近7天" to today.minusDays(6), "本月" to today.withDayOfMonth(1)).forEach { (label, first) ->
                        TextButton({
                            begin = first.toString()
                            end = today.toString()
                            pickingStart = null
                        }) { Text(label) }
                    }
                }
                DatePicker(
                    state = picker,
                    showModeToggle = false,
                    colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                    title = { Text(if (start) "开始日期" else "结束日期", Modifier.padding(16.dp)) }
                )
            }
        }
    }
}
