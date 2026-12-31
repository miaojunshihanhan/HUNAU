package com.campusbox.hunau.feature.water

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import androidx.compose.foundation.layout.*
import com.campusbox.hunau.shared.campuscard.loadCardHome
import com.campusbox.hunau.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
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
internal fun defaultDevice(bound: List<String>, last: String?): String {
    val valid = bound.filter { it.matches(Regex("[0-9]{6}")) }
    return last?.takeIf { it.matches(Regex("[0-9]{6}")) && (valid.isEmpty() || it in valid) }
        ?: valid.firstOrNull().orEmpty()
}

internal class WaterModel(
    private val last: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val send: (WaterAction, String) -> JSONObject) : ViewModel() {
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

    var details by mutableStateOf("")
        private set
    private var edited = false
    fun consume() { message = "" }
    init { run(WaterAction.ListDevices) }

    fun select(code: String) {
        if (!busy && code.length <= 6 && code.all { it in '0'..'9' }) {
            edited = true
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
        if (!query) details = ""
        viewModelScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    if (query) readRequest { send(action, code) } else send(action, code)
                }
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
                    if (!edited && !running) selected = defaultDevice(devices.map { it.first }, last())
                } else {
                    require(!result.isNull("returncode"))
                    val status = result.getString("returncode").uppercase()
                    val name = devices.firstOrNull { it.first == code }?.second.orEmpty()
                        .ifBlank { result.optString("posname").ifBlank { code } }
                    val success = status == "SUCCESS"
                    if (success) {
                        running = action == WaterAction.Start
                        if (running) save(code)
                    }
                    val outcome = when {
                        success && running -> "开启成功"
                        success -> "结束成功"
                        else -> result.optString("returnmsg").takeUnless {
                            it.isBlank() || it == "undefined" || it == "null"
                        } ?: "设备正在使用中，请通知小伙伴关水哦"
                    }
                    message = if (success) "$name · $outcome" else "${action.label}失败，$outcome"
                    details = responseDetails(response)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: WaterRejected) {
                message = "${action.label}失败，服务端未接受请求"
                details = e.details
            }
            catch (e: java.io.IOException) { message = if (query) "设备查询失败，请检查网络" else "操作结果待确认，请核对设备状态" }
            catch (e: CampusException) { message = e.reason }
            catch (e: Exception) { message = if (query) "设备查询失败，请重试" else "操作结果待确认，请核对设备状态" }
            finally { busy = false }
        }
    }
}

@Composable
internal fun WaterScreen(session: CampusSession, store: SessionStore, showBack: Boolean, back: () -> Unit) {
    val model = viewModel<WaterModel> {
         val http by lazy { appHttpClientBuilder(session).cookieJar(session).retryOnConnectionFailure(false).followRedirects(false).build() }
        WaterModel({ store.local.device(session.account) }, { store.local.saveDevice(session.account, it) }) { action, device ->
            val id = if (action == WaterAction.ListDevices || session.home == null)
                requireNotNull(loadCardHome(session).first.queryParameter("openid"))
            else requireNotNull(session.home?.queryParameter("openid"))
            val request = waterRequest(action, id, device)
            http.newCall(request).execute().use {
                if (!it.isSuccessful) throw ServiceHttpError(it.code)
                JSONObject(requireNotNull(it.body).string())
            }
        }
    }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (showBack) CampusBackButton(back)
        CampusHeader("用水服务")
        Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("绑定设备", style = MaterialTheme.typography.titleMedium)
                CampusIconAction("刷新绑定设备", { model.run(WaterAction.ListDevices) }, !model.busy) {
                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                }
            }
            model.devices.forEach { (code, name) ->
                TextButton(enabled = !model.busy && !model.running, onClick = { model.select(code) }) { Text(name) }
            }
        }
        DeviceNumberInput(model.selected, model::select, enabled = !model.busy && !model.running)
        val action = if (model.running) WaterAction.End else WaterAction.Start
        CampusActionButton(action.label, { model.run(action) }, Modifier.fillMaxWidth(),
            enabled = !model.busy && model.selected.length == 6, destructive = model.running)
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        OperationResult(model.message, consume = model::consume)
        if (model.details.isNotBlank()) OperationDetails(model.details)
        if (!showBack) Spacer(Modifier.height(100.dp))
    }
}
