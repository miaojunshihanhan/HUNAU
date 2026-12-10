package com.campusbox.hunau

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import android.net.Uri
import androidx.compose.ui.graphics.Color

@Composable
internal fun CampusApp() {
    var link by remember { mutableStateOf<Uri?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(containerColor = MaterialTheme.colorScheme.surface, bottomBar = {
        if (link != null) NavigationBar(containerColor = Color.White) {
            listOf("门禁码", "课表").forEachIndexed { index, name ->
                NavigationBarItem(selected = index == tab, onClick = { tab = index },
                    icon = { Text(if (index == 0) "▦" else "▤", fontSize = 24.sp) },
                    label = { Text(name) })
            }
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)) {
            val current = link
            when {
                current == null -> LoginScreen { link = it }
                tab == 1 -> TimetableScreen()
                else -> PaymentScreen(current, onChangeLink = { link = null })
            }
        }
    }
}
