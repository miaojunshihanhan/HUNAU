package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * @brief 校验门禁码链接并在登录时提交账号标识
 * @param onEnter 登录时接收 openid 的回调
 * @return 无
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun LoginScreen(onEnter: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    var input by remember { mutableStateOf("") }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    val openId = remember(input) {
        runCatching { java.net.URI(input.trim()) }.getOrNull()
            ?.takeIf { it.scheme.equals("https", true) && !it.host.isNullOrEmpty() }
            ?.let { Uri.parse(it.toString()).normalizeScheme() }
            ?.getQueryParameter("openid")?.takeIf { it.isNotBlank() }
    }
    Column(Modifier.fillMaxSize().padding(vertical = 16.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CampusHeader("校园账号登录")
            Spacer(Modifier.height(4.dp))
            BasicText(
                text = "此链接包含个人信息，不要泄露给他人！！",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleLarge.copy(
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                ),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 22.sp)
            )
            OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth().campusGlass(16.dp),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent
                ),
                label = { Text("门禁码链接") }, placeholder = { Text("粘贴完整 HTTPS 链接") }, singleLine = true,
                isError = input.isNotBlank() && openId == null)
            if (input.isNotBlank() && openId == null) Text("请粘贴含有 openid 参数的完整 HTTPS 链接。",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Button(colors = glassButtonColors(), onClick = { openId?.let(onEnter) }, enabled = openId != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).campusGlass(48.dp)) { Text("登录校园账号") }
            TextButton(onClick = { tutorial = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("如何获取门禁码链接？")
            }
        }
        if (!WindowInsets.isImeVisible) {
            TextButton(onClick = { uriHandler.openUri("https://github.com/miaojunshihanhan/HUNAU") },
                modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("GitHub 开源代码")
            }
            Text("此链接本地存储不上传云端", modifier = Modifier.align(Alignment.CenterHorizontally),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (tutorial) TutorialDialog(onDismiss = { tutorial = false })
}

/**
 * @brief 显示学校名称和当前页面标题
 * @param title 页面标题
 * @param name 持卡人姓名
 * @param studentNumber 学号
 * @return 无
 */
@Composable
internal fun CampusHeader(title: String, name: String? = null, studentNumber: String? = null) {
    Surface(color = androidx.compose.ui.graphics.Color.Transparent,
        shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().campusGlass()) {
        val captionColor = MaterialTheme.colorScheme.primary
        val captionStyle = MaterialTheme.typography.labelLarge
        Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("湖南农业大学", color = captionColor, style = captionStyle)
                Text(title, color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineMedium)
            }
            if (name != null || studentNumber != null) {
                Column(horizontalAlignment = Alignment.End) {
                    name?.let { Text(it, color = captionColor, style = captionStyle) }
                    studentNumber?.let { Text(it, color = captionColor, style = captionStyle) }
                }
            }
        }
    }
}
