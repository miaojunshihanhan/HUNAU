package com.campusbox.hunau.feature.recharge

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.readRequest

import androidx.compose.ui.graphics.Color
import android.content.Intent
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.*
import kotlinx.coroutines.*

internal class AlipayBalanceCheck(private val before: RechargeCard, val yuan: Int) {
    fun matches(after: RechargeCard): Boolean {
        if (before.serial != after.serial || before.serial.isBlank()) return false
        val initial = before.balance?.toBigDecimalOrNull() ?: return false
        val latest = after.balance?.toBigDecimalOrNull() ?: return false
        return (latest - initial).compareTo(yuan.toBigDecimal()) == 0
    }
}

internal class RechargeModel(private val api: RechargeApi, private val expired: () -> Unit) : ViewModel() {
    var card by mutableStateOf<RechargeCard?>(null)
    var amount by mutableStateOf("")
    var method by mutableStateOf(PayMethod.WeChat)
    var confirming by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var checkout by mutableStateOf<Checkout?>(null)
    var external by mutableStateOf(false)
    private var order: WxOrder? = null
    private var pending = false
    var submitting by mutableStateOf(false)
        private set
    private var alipay: AlipayBalanceCheck? = null

    private fun runRequest(failure: String, action: suspend () -> Unit) {
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpired) {
                expired()
            } catch (e: Exception) {
                message = if (pending) "支付结果待确认，请核对余额和支付记录" else message.ifBlank { failure }
            } finally {
                busy = false
            }
        }
    }

    fun refresh() = refreshCard(false)

    private fun refreshCard(returned: Boolean) {
        if (busy || checkout != null || external || confirming) return
        runRequest("无法读取校园卡，请检查当前是否处于可充值时段") {
            val current = order
            if (current != null) {
                when (withContext(Dispatchers.IO) { readRequest { api.status(current) } }) {
                    PayStatus.Success -> message = "充值成功"
                    PayStatus.Failed -> message = "支付未完成"
                    PayStatus.Pending -> message = "支付结果待确认，请稍后刷新"
                }
                if (message == "充值成功" || message == "支付未完成") {
                    order = null
                    pending = false
                }
            } else if (pending) message = "支付结果待确认，请核对余额和支付记录"
            val check = alipay
            val attempts = if (returned && check != null) 3 else 1
            if (check != null) message = "正在核对校园卡余额…"
            repeat(attempts) { index ->
                if (index > 0) delay(2000)
                val latest = try {
                    withContext(Dispatchers.IO) { readRequest { api.info() } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SessionExpired) {
                    throw e
                } catch (e: Exception) {
                    if (check == null) throw e
                    message = "余额查询失败，请稍后刷新核对"
                    return@runRequest
                }
                card = latest
                if (check == null) return@runRequest
                if (check.matches(latest)) {
                    message = "充值成功"
                    alipay = null
                    pending = false
                    return@runRequest
                }
            }
            message = "暂未核实到账，请刷新余额或查看支付宝账单"
        }
    }

    fun pay() {
        val target = card ?: return
        val yuan = rechargeYuan(amount) ?: return
        if (busy || !confirming || checkout != null || external) return
        confirming = false
        val selected = method
        submitting = true
        runRequest("订单状态未知，请核对支付记录后再充值") {
            pending = true
            alipay = null
            order = null
            try {
                val result = withContext(Dispatchers.IO) { api.create(target, yuan, selected) }
                order = result.order
                if (selected == PayMethod.Alipay) alipay = AlipayBalanceCheck(target, yuan)
                checkout = result
            } catch (e: SessionExpired) {
                throw e
            } catch (e: CampusException) {
                pending = false
                message = e.reason
            } finally {
                submitting = false
                amount = ""
            }
        }
    }

    fun closeCheckout() {
        val returned = external
        checkout = null
        external = false
        refreshCard(returned)
    }
}

@Composable
internal fun RechargeScreen(model: RechargeModel, showBack: Boolean, clearance: Dp, back: () -> Unit) {
    PredictiveBackHandler(enabled = model.submitting) { events -> events.collect {} }
    LaunchedEffect(model) { model.refresh() }
    val card = model.card
    val account = listOfNotNull(card?.name, card?.serial).filter(String::isNotBlank).joinToString(" · ")
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showBack) CampusBackButton { if (!model.submitting) back() }
        CampusHeader("校园卡充值")
        Column(Modifier.fillMaxWidth().campusGlass().padding(16.dp)) {
            if (account.isNotEmpty()) Text(account, style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("余额", style = MaterialTheme.typography.headlineMedium)
                    Text(card?.balance?.let { "¥$it" } ?: "—", style = MaterialTheme.typography.titleLarge)
                }
                CampusIconAction("刷新余额", model::refresh, !model.busy) {
                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(24.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PayMethod.entries.forEach { option ->
                val active = model.method == option
                val brand = if (option == PayMethod.WeChat) Color(0xFF1AAD19) else Color(0xFF1677FF)
                CampusFilledButton({ model.method = option }, Modifier.weight(1f), enabled = !model.busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (active) brand else if (option == PayMethod.WeChat) Color(0xFFE9F7E9) else Color(0xFFEAF2FF),
                        contentColor = Color(0xFF06130F)),
                    contentPadding = PaddingValues(8.dp)) {
                    val logo = if (option == PayMethod.WeChat) R.drawable.ic_recharge_wcpay else R.drawable.ic_recharge_alipay
                    Icon(painterResource(logo), null, Modifier.size(20.dp),
                        tint = if (active) Color.White else Color.Unspecified)
                    Spacer(Modifier.width(6.dp))
                    Text(option.label, color = if (active) Color.White else Color(0xFF06130F),
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        RechargeControls(model.amount, { model.amount = it }, !model.busy, card != null) {
            model.confirming = true
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            Text(
                buildAnnotatedString {
                    append("单次充值金额不可大于")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)) {
                        append("1000元")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        OperationResult(model.message, "校园卡充值成功") { model.message = "" }
        Spacer(Modifier.height(clearance))
    }
    if (model.confirming) CampusGlassAlertDialog(onDismissRequest = { model.confirming = false },
        title = { Text("确认充值") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$account")
                CampusInfoRow("充值金额", "${model.amount} 元")
                CampusInfoRow("付款来源", "${model.method.label}")
            }
        },
        confirmButton = { TextButton(onClick = model::pay) { Text("确认充值") } },
        dismissButton = { TextButton(onClick = { model.confirming = false }) { Text("取消") } })
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.closeCheckout()
    }
    model.checkout?.let { checkout ->
        Cashier(checkout, model::closeCheckout) { intent ->
            launcher.launch(intent)
            model.external = true
            model.checkout = null
        }
    }
}

@Suppress("SetJavaScriptEnabled")
@Composable
private fun Cashier(checkout: Checkout, close: () -> Unit, launch: (Intent) -> Unit) {
    var error by remember { mutableStateOf("") }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().padding(16.dp)) {
                CampusBackButton { close() }
                if (error.isNotEmpty()) Text(error)
                else AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val uri = request.url
                                if (uri.scheme == "https") return false
                                val target = when {
                                    checkout.order != null && uri.scheme == "weixin" && uri.host == "wap" -> "com.tencent.mm"
                                    checkout.order == null && uri.scheme in listOf("alipays", "alipay") -> "com.eg.android.AlipayGphone"
                                    else -> return true
                                }
                                try {
                                    launch(Intent(Intent.ACTION_VIEW, uri).setPackage(target))
                                } catch (_: android.content.ActivityNotFoundException) {
                                    error = "无法打开支付应用，请检查是否已安装"
                                }
                                return true
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, issue: WebResourceError) {
                                if (request.isForMainFrame) error = "收银台加载失败，请返回核对支付状态"
                            }
                        }
                        if (checkout.postBody != null) postUrl(checkout.url, checkout.postBody.toByteArray())
                        else loadUrl(checkout.url, mapOf("Referer" to "https://$CARD/"))
                    }
                }, onRelease = { it.destroy() }, update = {})
            }
        }
    }
}
