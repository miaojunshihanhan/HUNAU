package com.campusbox.hunau

import android.net.Uri
import android.content.Intent
import android.content.ActivityNotFoundException
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.*
import androidx.compose.runtime.*

@Composable
internal fun PaymentScreen(link: Uri, onChangeLink: () -> Unit) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    Text("门禁码", style = MaterialTheme.typography.headlineMedium)
    Button(onClick = {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, link))
        } catch (_: ActivityNotFoundException) {
            failed = true
        }
    }) { Text("打开门禁码链接") }
    if (failed) Text("请安装可打开网页的浏览器。")
    TextButton(onClick = onChangeLink) { Text("更换链接") }
}
