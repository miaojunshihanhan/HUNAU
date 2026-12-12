package com.campusbox.hunau.feature.login
import com.campusbox.hunau.ui.*

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import com.campusbox.hunau.app.*
import kotlinx.coroutines.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign


@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun LoginScreen(onEnter: (CampusSession) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(vertical = 16.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CampusHeader("校园账号登录")
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth().campusGlass(16.dp),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent
                ),
                label = { Text("学号") }, enabled = !busy, singleLine = true)
            OutlinedTextField(value = password, onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth().campusGlass(16.dp), shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent),
                label = { Text("统一身份认证密码") }, singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation())
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            Button(colors = glassButtonColors(), onClick = {
                if (!busy) {
                    busy = true
                    message = ""
                    scope.launch {
                        try {
                            val session = CampusSession(input.trim())
                            val secret = password
                            withContext(Dispatchers.IO) { session.login(secret) }
                            onEnter(session)
                        } catch (e: CancellationException) { throw e }
                        catch (e: CampusException) { message = e.reason + (e.code?.let { "（$it）" } ?: "") }
                        catch (e: java.net.SocketTimeoutException) { message = "连接学校认证服务超时，请稍后重试" }
                        catch (e: java.net.UnknownHostException) { message = "无法解析学校认证服务地址，请检查网络" }
                        catch (e: javax.net.ssl.SSLException) { message = "与学校认证服务建立安全连接失败" }
                        catch (e: org.json.JSONException) { message = "学校认证响应格式异常，请稍后重试" }
                        catch (e: java.io.IOException) { message = "网络连接失败，请重试" }
                        catch (e: Exception) { message = "未能完成校园认证，请重试" }
                        finally { password = ""; busy = false }
                    }
                }
            }, enabled = !busy && input.isNotBlank() && password.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).campusGlass(48.dp)) { Text(if (busy) "正在登录" else "登录校园账号") }
        }
        if (!WindowInsets.isImeVisible) {
            Text("使用学校统一身份认证", modifier = Modifier.align(Alignment.CenterHorizontally),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
