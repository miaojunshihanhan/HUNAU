package com.campusbox.hunau.feature.water

import androidx.compose.foundation.layout.*
import android.util.Log
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.campusbox.hunau.app.*
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject

internal enum class WaterAction(val path: String, val label: String) {
    ListDevices("getBindTermList", "查询绑定设备"),
    Start("termcodeOpenValve", "开始用水"),
    End("endUse", "结束用水")
}

internal fun waterRequest(action: WaterAction, openId: String, device: String): Request {
    val form = FormBody.Builder().add("openid", openId)
    if (action != WaterAction.ListDevices) {
        require(device.matches(Regex("[0-9]{6}")))
        form.add("poscode", device)
    }
    val query = action == WaterAction.ListDevices
    val group = if (query) "bathroom" else "boiling"
    val referer = if (query) HttpUrl.Builder().scheme("https").host(CARD)
        .addPathSegments("waterpage/waterHomePage").addQueryParameter("openid", openId)
        .addQueryParameter("displayflag", "1").addQueryParameter("id", "45").build().toString()
    else "https://$CARD/"
    return Request.Builder().url("https://$CARD/$group/${action.path}")
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Origin", "https://$CARD")
        .header("Referer", referer)
        .header("Accept", "application/json, text/javascript, */*; q=0.01")
        .post(form.build()).build()
}

private fun responseDetails(response: JSONObject): String {
    val result = response.optJSONObject("resultData")
    return listOf("设备" to result?.opt("posname"), "结果" to result?.opt("returncode"),
        "说明" to (result?.opt("returnmsg") ?: response.opt("message") ?: response.opt("msg")),
        "流水号" to result?.opt("cmdrecno")).mapNotNull { (label, value) ->
        if (value is Number || value is String && value.isNotBlank()) "$label：$value" else null
    }.joinToString("\n")
}
private class WaterRejected(val details: String) : Exception()
internal class WaterModel(private val send: (WaterAction, String) -> JSONObject) : ViewModel() {
    var devices by mutableStateOf(emptyList<Pair<String,String>>())
        private set
    var selected by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    init { run(WaterAction.ListDevices) }

    fun select(code: String) {
        if (!busy && code.length <= 6 && code.all { it in '0'..'9' }) {
            selected = code
            message = ""
        }
    }

    fun run(action: WaterAction) {
        val code = selected
        val query = action == WaterAction.ListDevices
        if (busy || (!query && code.length != 6)) return
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                val response = withContext(Dispatchers.IO) { send(action, code) }
                when (response.get("success")) {
                    false -> throw WaterRejected(responseDetails(response))
                    true -> Unit
                    else -> error("invalid success")
                }
                val result = response.getJSONObject("resultData")
                if (query) {
                    val list = result.optJSONArray("data")
                    devices = (0 until (list?.length() ?: 0)).map { index ->
                        val row = list!!.getJSONObject(index)
                        row.getString("poscode") to row.optString("posname")
                    }
                    if (selected.isEmpty()) selected = devices.firstOrNull { it.first.matches(Regex("[0-9]{6}")) }?.first.orEmpty()
                    if (devices.isEmpty()) message = "暂无绑定设备"
                } else {
                    require(!result.isNull("returncode"))
                    val status = result.getString("returncode").uppercase()
                    val name = devices.firstOrNull { it.first == code }?.second.orEmpty()
                        .ifBlank { result.optString("posname").ifBlank { code } }
                    val success = status == "SUCCESS"
                    if (success) running = action == WaterAction.Start
                    val outcome = when {
                        success && running -> "开启成功"
                        success -> "结束成功"
                        else -> result.optString("returnmsg").takeUnless {
                            it.isBlank() || it == "undefined" || it == "null"
                        } ?: "设备正在使用中，请通知小伙伴关水哦"
                    }
                    message = buildString {
                        append("$name：$outcome\n结果：$status")
                        if (!result.isNull("cmdrecno")) append("\n流水号：${result.getString("cmdrecno")}")
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: WaterRejected) { message = ("服务端拒绝了本次${action.label}请求\n" + e.details).trimEnd() }
            catch (e: java.io.IOException) { message = "请检查网络" }
            catch (e: CampusException) { message = e.reason }
            catch (e: Exception) { message = "服务响应异常，请重试" }
            finally { busy = false }
        }
    }
}

@Composable
internal fun WaterScreen(session: CampusSession, store: SessionStore, back: () -> Unit) {
    val model = viewModel<WaterModel> {
        val http = appHttpClientBuilder().cookieJar(session).retryOnConnectionFailure(false).followRedirects(false).build()
        WaterModel { action, device ->
            val id = store.savedOpenId(session)
            val request = waterRequest(action, id, device)
            Log.d("WaterService", "${request.method} ${request.url.host}${request.url.encodedPath} openidSource=local")
            http.newCall(request).execute().use {
                Log.d("WaterService", "${action.path} HTTP ${it.code} type=${it.body?.contentType()?.let { type -> type.type + "/" + type.subtype }} elapsedMs=${it.receivedResponseAtMillis - it.sentRequestAtMillis}")
                if (!it.isSuccessful) throw CampusException("校园卡服务返回 HTTP ${it.code}")
                JSONObject(requireNotNull(it.body).string())
            }
        }
    }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(onClick = back) { Text("返回") }
        CampusHeader("用水服务")
        Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("绑定设备", style = MaterialTheme.typography.titleMedium)
                TextButton(enabled = !model.busy, onClick = { model.run(WaterAction.ListDevices) }) { Text("刷新") }
            }
            model.devices.forEach { (code, name) ->
                TextButton(enabled = !model.busy && !model.running, onClick = { model.select(code) }) { Text(name) }
            }
        }
        CampusTextField(model.selected, model::select, "六位设备编号", enabled = !model.busy && !model.running,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        val action = if (model.running) WaterAction.End else WaterAction.Start
        Button(onClick = { model.run(action) }, enabled = !model.busy && model.selected.length == 6,
            colors = ButtonDefaults.buttonColors(containerColor = if (model.running) MaterialTheme.colorScheme.error else Color(0xFF2E7D32),
                contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(action.label) }
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (model.message.isNotEmpty()) Text(model.message)
    }
}
