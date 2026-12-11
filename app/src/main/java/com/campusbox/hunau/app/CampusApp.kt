package com.campusbox.hunau.app

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.feature.login.LoginScreen
import com.campusbox.hunau.navigation.CampusNavigation

@Composable
internal fun CampusApp() {
    val context = LocalContext.current.applicationContext
    val session = remember(context) { SessionStore(context) }
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        val account = session.openId
        if (account == null) {
            Box(Modifier.padding(horizontal = 16.dp)) { LoginScreen(session::bind) }
        } else {
            key(account) { CampusNavigation(account) { session.bind(null) } }
        }
    }
}
