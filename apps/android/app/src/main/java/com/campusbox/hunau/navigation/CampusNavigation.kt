package com.campusbox.hunau.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.campusbox.hunau.ui.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.*
import com.campusbox.hunau.feature.update.*
import com.campusbox.hunau.feature.score.*
import com.campusbox.hunau.feature.repair.*
import com.campusbox.hunau.feature.notice.*
import com.campusbox.hunau.feature.homework.*
import com.campusbox.hunau.feature.leave.*
import com.campusbox.hunau.feature.payment.*
import com.campusbox.hunau.feature.timetable.*
import com.kyant.backdrop.backdrops.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Destination(val route: String) {
    Notices("notices"), Homework("homework"),
    Card("card"), Timetable("timetable"), Water("water"), Electricity("electricity"), Recharge("recharge"), Transactions("transactions"), Repair("repair"), Leave("leave"), Survey("survey"), Bus("bus"), Library("library"), Score("score"), Profile("profile")
}

private const val CampusGraph = "campus"

internal fun NavController.openPage(destination: Destination) {
    navigate("more/" + destination.route) { launchSingleTop = true }
}

internal fun NavController.selectTab(destination: Destination) {
    if (currentDestination?.route == destination.route) return
    val current = currentDestination ?: return
    navigate(destination.route) {
        popUpTo(current.id) { inclusive = true; saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
internal fun CampusNavigation(account: com.campusbox.hunau.app.CampusSession, updates: Updates, session: com.campusbox.hunau.app.SessionStore, onChangeLink: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val backdrop = rememberLayerBackdrop()
    val context = LocalContext.current.applicationContext
    val feedback = LocalFeedback.current
    var dockKeys by remember { mutableStateOf(session.local.setting("dock_order")?.split(',')?.filter { it.isNotBlank() }
        ?.map { if (it == "考试安排" || it == "学习通通知") "学习通知" else it }?.distinct()?.take(3)
        ?: listOf("门禁码", "课表")) }
    val dockItems = remember(dockKeys) { dockKeys.mapNotNull { key ->
        when (key) { "门禁码" -> DockItem(Destination.Card, key); "课表" -> DockItem(Destination.Timetable, key); "用水服务" -> DockItem(Destination.Water, key); "宿舍电费" -> DockItem(Destination.Electricity, key); "校园卡充值" -> DockItem(Destination.Recharge, key)
            "消费记录" -> DockItem(Destination.Transactions, key)
            "后勤报修" -> DockItem(Destination.Repair, key)
            "假期去向问卷" -> DockItem(Destination.Survey, "问卷")
            "图书馆" -> DockItem(Destination.Library, key)
            "校园巴士" -> DockItem(Destination.Bus, key)
            "请假申请" -> DockItem(Destination.Leave, key)
            "成绩查询" -> DockItem(Destination.Score, key)
            "课程作业" -> DockItem(Destination.Homework, key)
            "学习通知" -> DockItem(Destination.Notices, key)
            else -> null
        }
    } + fixedDockItem }
    val route = entry?.destination?.route
    var child by remember { mutableStateOf(false) }
    LaunchedEffect(route) { if (route?.substringAfterLast("/") !in listOf("repair","leave","homework","library")) child = false }
    val showDock = !child && dockItems.any { it.destination.route == route }
    fun openFromMore(destination: Destination) {
        if (dockItems.any { it.destination == destination }) nav.selectTab(destination)
        else nav.openPage(destination)
    }
    var surveyTitle by remember(account) { mutableStateOf<String?>(null) }
    val homeworkLink = LocalHomeworkLink.current
    LaunchedEffect(homeworkLink.value) {
        if (homeworkLink.value != null) openFromMore(Destination.Homework)
    }
    val courseRequest = LocalCourseLink.current.value
    LaunchedEffect(courseRequest) {
        if (courseRequest != null) openFromMore(Destination.Timetable)
    }
    val startRoute = androidx.compose.runtime.saveable.rememberSaveable { dockItems.first().destination.route }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            // 纵向安全距离由页面放入滚动内容，导航切换时不再改变整个视口的高度。
            val pageInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            NavHost(nav, startDestination = startRoute, modifier = Modifier.windowInsetsPadding(pageInsets), route = CampusGraph,
                enterTransition = {
                    if (targetState.destination.route?.startsWith("more/") == true)
                        slideInHorizontally(tween(240)) { it * 12 / 100 } + fadeIn(tween(240))
                    else EnterTransition.None
                }, exitTransition = {
                    if (targetState.destination.route?.startsWith("more/") == true)
                        slideOutHorizontally(tween(240)) { -it / 25 } + fadeOut(tween(180))
                    else ExitTransition.None
                }, popEnterTransition = {
                    if (initialState.destination.route?.startsWith("more/") == true)
                        slideInHorizontally(tween(200)) { -it / 25 } + fadeIn(tween(200))
                    else EnterTransition.None
                }, popExitTransition = {
                    if (initialState.destination.route?.startsWith("more/") == true)
                        slideOutHorizontally(tween(200)) { it * 12 / 100 } + fadeOut(tween(200))
                    else ExitTransition.None
                }) {
                for (secondary in listOf(false, true)) {
                val prefix = if (secondary) "more/" else ""
                val bottomClearance = if (secondary) 0.dp else 100.dp
                composable(prefix + Destination.Card.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<CardViewModel>(graph) {
                        val token = session.generation
                        CardViewModel(load = {
                            try {
                                withContext(Dispatchers.IO) { fetchCard(account) }.also { session.saveHolder(token, it.holder) }
                            } catch (e: com.campusbox.hunau.app.SessionExpired) {
                                if (session.current === account) session.bind(null)
                                throw e
                            }
                        })
                    }
                    DisposableEffect(page, model) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_START -> model.enter()
                                Lifecycle.Event.ON_STOP -> model.leave()
                                else -> Unit
                            }
                        }
                        page.lifecycle.addObserver(observer)
                        onDispose {
                            page.lifecycle.removeObserver(observer)
                            model.leave()
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        PaymentScreen(model.state, model::refresh, bottomClearance,
                            showBack = secondary, back = { nav.popBackStack() })
                    }
                }
                if (!secondary) composable(Destination.Profile.route) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Profile(updates, bottomClearance, session.holder, onChangeLink,
                            { openFromMore(Destination.Water) },
                            { openFromMore(Destination.Timetable) },
                            { openFromMore(Destination.Card) },
                            { openFromMore(Destination.Electricity) },
                            { openFromMore(Destination.Recharge) },
                            { openFromMore(Destination.Transactions) },
                            { openFromMore(Destination.Repair) },
                            { openFromMore(Destination.Leave) },
                            { openFromMore(Destination.Survey) }, { openFromMore(Destination.Bus) }, { openFromMore(Destination.Library) },
                            { openFromMore(Destination.Score) },
                            { openFromMore(Destination.Notices) }, { openFromMore(Destination.Homework) }, dockKeys) { selected ->
                                dockKeys = selected
                                session.local.setSetting("dock_order", selected.joinToString(","))
                            }
                    }
                }
                composable(prefix + Destination.Homework.route) { page ->
                    var detail by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
                    LaunchedEffect(homeworkLink.value) {
                        homeworkLink.value?.let { detail = it; homeworkLink.value = null }
                    }
                    SideEffect { if (nav.currentDestination?.route == page.destination.route) child = detail != null }
                    ChildBack(detail != null,false,{ detail = null }) {
                        HomeworkScreen(account, page.lifecycle, secondary, if (detail == null) bottomClearance else 0.dp,
                            detail, { detail = it }, { nav.popBackStack() })
                    }
                }
                composable(prefix + Destination.Notices.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<NoticeModel>(graph, key = "notices-" + account.account + "-" + session.generation) {
                        NoticeModel(NoticeApi(account)) {
                            if (session.current === account) session.bind(null)
                        }
                    }
                    NoticeScreen(model, bottomClearance, secondary,
                        onHomework = { openFromMore(Destination.Homework) },
                        onSurvey = { title ->
                            surveyTitle = title
                            // 从更多进入时先移除通知页，底栏入口本身已在根层。
                            if (secondary) nav.popBackStack()
                            openFromMore(Destination.Survey)
                        }) { nav.popBackStack() }
                }
                composable(prefix + Destination.Score.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<ScoreModel>(graph, key = "score-" + account.account + "-" + session.generation) {
                        val gateway = AcademicGateway(account)
                        val desktop = DesktopScores(account)
                        ScoreModel(ScoreApi(gateway::token, gateway::grades), desktop::load, desktop::loadExams) {
                            session.saveSession(account)
                        }
                    }
                    ScoreScreen(model, secondary, bottomClearance) { nav.popBackStack() }
                }
                composable(prefix + Destination.Survey.route) {
                    key(account.account, session.generation) {
                        SurveyScreen(account, secondary, bottomClearance, surveyTitle, { surveyTitle = null }) { nav.popBackStack() }
                    }
                }
                composable(prefix + Destination.Library.route) { page ->
                    val model = viewModel<com.campusbox.hunau.feature.library.LibraryModel> {
                        com.campusbox.hunau.feature.library.LibraryModel(account)
                    }
                    SideEffect { if (nav.currentDestination?.route == page.destination.route) child = model.child }
                    com.campusbox.hunau.feature.library.LibraryScreen(model, secondary, if (model.child) 0.dp else bottomClearance) { nav.popBackStack() }
                }
                composable(prefix + Destination.Bus.route) { page ->
                    BusScreen(page.lifecycle, secondary, bottomClearance) { nav.popBackStack() }
                }
                composable(prefix + Destination.Leave.route) {
                    val model = viewModel<LeaveModel> { LeaveModel(LeaveApi(account)) }
                    SideEffect { if (nav.currentDestination?.route == prefix + Destination.Leave.route) child = model.child }
                    ChildBack(model.child, model.writing, model::back) {
                        LeaveScreen(model, secondary, if (model.child) 0.dp else bottomClearance) { nav.popBackStack() }
                    }
                }
                composable(prefix + Destination.Repair.route) {
                    val model = viewModel<RepairModel> {
                        RepairModel(RepairApi(account, session.holder.name.orEmpty(), session.holder.studentNumber ?: account.account))
                    }
                    SideEffect { if (nav.currentDestination?.route == prefix + Destination.Repair.route) child = model.child }
                    ChildBack(model.child, model.writing, model::back) {
                        RepairScreen(model, secondary, if (model.child) 0.dp else bottomClearance) { nav.popBackStack() }
                    }
                }
                composable(prefix + Destination.Transactions.route) {
                    TransactionsScreen(account, secondary, bottomClearance) { nav.popBackStack() }
                }
                composable(prefix + Destination.Recharge.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<RechargeModel>(graph, key = account.account) {
                        RechargeModel(RechargeApi(account)) {
                            if (session.current === account) session.bind(null)
                        }
                    }
                    RechargeScreen(model, secondary, bottomClearance) { nav.popBackStack() }
                }
                composable(prefix + Destination.Electricity.route) {
                    com.campusbox.hunau.feature.electricity.ElectricityScreen(account, secondary, bottomClearance) { nav.popBackStack() }
                }
                composable(prefix + Destination.Water.route) {
                    com.campusbox.hunau.feature.water.WaterScreen(account, session, showBack = secondary) { nav.popBackStack() }
                }
                composable(prefix + Destination.Timetable.route) {
                    val model = viewModel<TimetableViewModel> { TimetableViewModel(TimetableRepository(context, account.account), AcademicGateway(account)) {
                        if (session.current === account) {
                            feedback.show("请重新登录后再次导入课表", FeedbackKind.Failure)
                            session.bind(null)
                        }
                    } }
                    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) { TimetableScreen(model, bottomClearance, showBack = secondary) { nav.popBackStack() } }
                }
                }
            }
        }
        if (showDock) key(dockItems) {
            CampusDock(route, dockItems, nav::selectTab, backdrop, Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)))
        }
        if (showDock && updates.showNotice && feedback.current == null &&
            WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0) {
            val release = updates.release
            if (release != null) UpdateNotice(release, backdrop,
                onDismiss = updates::dismissNotice, onOpen = updates::openRelease,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)))
        }
        CampusFeedbackHost(feedback, Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
            .padding(bottom = if (showDock && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0) 96.dp else 0.dp))
    }
}

@Composable
internal fun ChildBack(enabled: Boolean, writing: Boolean, back: () -> Unit, content: @Composable () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    var tracking by remember { mutableStateOf(false) }
    val animated by animateFloatAsState(progress, tween(if (tracking) 0 else 150), label = "返回进度")
    PredictiveBackHandler(enabled) { events ->
        tracking = true
        try {
            events.collect { if (!writing) progress = it.progress }
            if (!writing) back()
        } finally {
            tracking = false
            progress = 0f
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        translationX = size.width * .12f * animated
        alpha = 1f - .45f * animated
    }) { content() }
}
