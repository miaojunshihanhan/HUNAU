package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * @brief 校验门禁码链接并在登录时提交账号标识
 * @param onEnter 登录时接收 openid 的回调
 * @return 无
 */
@Composable
internal fun LoginScreen(onEnter: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    val openId = remember(input) {
        runCatching { java.net.URI(input.trim()) }.getOrNull()
            ?.takeIf { it.scheme.equals("https", true) && !it.host.isNullOrEmpty() }
            ?.let { Uri.parse(it.toString()).normalizeScheme() }
            ?.getQueryParameter("openid")?.takeIf { it.isNotBlank() }
    }
    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CampusHeader("校园账号登录")
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("门禁码链接") }, placeholder = { Text("粘贴完整 HTTPS 链接") }, singleLine = true,
            isError = input.isNotBlank() && openId == null)
        if (input.isNotBlank() && openId == null) Text("请粘贴含有 openid 参数的完整 HTTPS 链接。",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Button(onClick = { openId?.let(onEnter) }, enabled = openId != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("登录校园账号") }
        TextButton(onClick = { tutorial = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("如何获取门禁码链接？")
        }
    }
    if (tutorial) TutorialDialog(onDismiss = { tutorial = false })
}

/**
 * @brief 显示学校名称和当前页面标题
 * @param title 页面标题
 * @return 无
 */
@Composable
internal fun CampusHeader(title: String) {
    Surface(color = androidx.compose.ui.graphics.Color(0xFF154D40),
        shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("湖南农业大学", color = androidx.compose.ui.graphics.Color(0xFFBFE5CF),
                style = MaterialTheme.typography.labelLarge)
            Text(title, color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.headlineMedium)
        }
    }
}
