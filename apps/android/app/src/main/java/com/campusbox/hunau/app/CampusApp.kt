package com.campusbox.hunau.app

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.notification.*
import androidx.compose.foundation.layout.*
import com.campusbox.hunau.ui.*
import com.campusbox.hunau.feature.timetable.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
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
import kotlinx.coroutines.delay

@Composable
internal fun CampusApp() {
    val context = LocalContext.current.applicationContext
    var retry by remember { mutableIntStateOf(0) }
    val loaded by produceState<Result<SessionStore>?>(null, retry) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { SessionStore.get(context) } }
    }
    val session = loaded?.getOrNull()
    if (session == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (loaded == null) CircularProgressIndicator()
            else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("本地数据暂时无法读取")
                CampusRefreshAction("刷新本地数据", { retry++ })
            }
        }
        return
    }
    val updates = viewModel<Updates>()
    LaunchedEffect(updates) { updates.check(false) }
    updates.release?.takeIf { updates.showDialog }?.let { release ->
        UpdateDialog(release, dismiss = updates::dismiss, onDisableReminders = {
            updates.setEnabled(false)
            updates.dismiss()
        })
    }
    val colors = MaterialTheme.colorScheme
    val background = androidx.compose.ui.graphics.Brush.verticalGradient(
        listOf(
            androidx.compose.ui.graphics.lerp(colors.surface, colors.primary, 0.035f),
            colors.surface,
            androidx.compose.ui.graphics.lerp(colors.surface, colors.primary, 0.06f)
        )
    )
    val feedback = remember { FeedbackState() }
    LaunchedEffect(session) {
        val restored = session.current ?: return@LaunchedEffect
        withFrameNanos { }
        try {
            withContext(Dispatchers.IO) { restored.checkRestoredSession() }
        } catch (e: Exception) {
            if (session.current === restored && (e is LoginProblem || e is SessionExpired))
                feedback.show("请重新登录",FeedbackKind.Failure)
        }
    }
    CompositionLocalProvider(LocalFeedback provides feedback) {
    Box(Modifier.fillMaxSize().background(background)) {
        val writeFailed by session.local.writeFailure.collectAsState()
        val account = session.current
        LaunchedEffect(account) {
            CampusNotifications.ensure(context)
            if (account != null) {
                // Let the first screen settle before starting network and database work.
                delay(2_000)
                runBackgroundRefresh(context)
            }
            CourseReminderScheduler.refresh(context)
            if (account == null) com.campusbox.hunau.feature.homework.HomeworkAlerts.run(context)
        }
        if (account == null) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 16.dp)) {
                LoginScreen { value, password -> session.bind(value, password) }
            }
        } else {
            CompositionLocalProvider(LocalOwner provides account.account) {
                key(account) { CampusNavigation(account, updates, session) { session.bind(null) } }
            }
        }
        if (account == null) CampusFeedbackHost(feedback, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        if (writeFailed) Text("本地保存失败，请检查存储空间", Modifier.align(Alignment.TopCenter).safeDrawingPadding(), color = colors.error)
    }
    }
}
