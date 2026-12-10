package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.foundation.*

@Composable
internal fun TutorialDialog(onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("获取门禁码链接") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("登录校园门户，打开自己的门禁码页面。", "打开页面菜单，选择“复制链接”。",
                    "返回本应用，在输入框中粘贴链接，点击“进入”。").forEachIndexed { i, step ->
                    Text("${i + 1}. $step")
                    Box(Modifier.fillMaxWidth().height(88.dp).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                        Text("步骤 ${i + 1} 配图位", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } })
}
