package com.campusbox.hunau.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.campusbox.hunau.feature.update.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.feature.login.LoginScreen
import com.campusbox.hunau.navigation.CampusNavigation

@Composable
internal fun CampusApp() {
    val context = LocalContext.current.applicationContext
    val session = remember(context) { SessionStore(context) }
    val updates = viewModel<Updates>()
    LaunchedEffect(updates) { updates.check(false) }
    updates.release?.let { release ->
        UpdateDialog(release, dismiss = updates::dismiss, onDisableReminders = {
            updates.setEnabled(false)
            updates.dismiss()
        })
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val account = session.current
        if (account == null) {
            Box(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) { LoginScreen(session::bind) }
        } else {
            key(account) { CampusNavigation(account, updates, session) { session.bind(null) } }
        }
    }
}
