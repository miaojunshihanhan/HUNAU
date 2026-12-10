package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.runtime.saveable.rememberSaveable

@Composable
internal fun LoginScreen(onEnter: (Uri) -> Unit) {
    var input by remember { mutableStateOf("") }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    val uri = remember(input) {
        runCatching { java.net.URI(input.trim()) }.getOrNull()
            ?.takeIf { it.scheme.equals("https", true) && !it.host.isNullOrEmpty() }
            ?.let { Uri.parse(it.toString()).normalizeScheme() }
    }
    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(top = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("校园账号登录", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = { tutorial = true }) { Text("教程") }
        }
        OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("粘贴教程中获取的链接") }, singleLine = true,
            isError = input.isNotBlank() && uri == null)
        if (input.isNotBlank() && uri == null) Text("请输入完整的 https:// 链接。")
        Button(onClick = { uri?.let(onEnter) }, enabled = uri != null) { Text("进入") }
    }
    if (tutorial) TutorialDialog(onDismiss = { tutorial = false })
}
