package com.campusbox.hunau.navigation

import androidx.compose.foundation.background
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import android.app.Activity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*
import com.campusbox.hunau.feature.update.*
import com.campusbox.hunau.feature.score.*
import com.campusbox.hunau.feature.repair.*
import com.campusbox.hunau.feature.notice.*
import com.campusbox.hunau.feature.leave.*
import com.campusbox.hunau.feature.payment.*
import com.campusbox.hunau.feature.timetable.*
import com.kyant.backdrop.backdrops.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Destination(val route: String) {
    Notices("notices"),
    Card("card"), Timetable("timetable"), Water("water"), Electricity("electricity"), Recharge("recharge"), Transactions("transactions"), Repair("repair"), Leave("leave"), Score("score"), Profile("profile")
}

private const val CampusGraph = "campus"

internal fun NavController.openPage(destination: Destination) {
    navigate(destination.route) { launchSingleTop = true }
}

internal fun NavController.selectTab(destination: Destination) {
    if (currentDestination?.route == destination.route) return
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = destination != Destination.Profile
    }
}

@Composable
internal fun CampusNavigation(account: com.campusbox.hunau.app.CampusSession, updates: Updates, session: com.campusbox.hunau.app.SessionStore, onChangeLink: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val backdrop = rememberLayerBackdrop()
    val context = LocalContext.current.applicationContext
    val activity = LocalContext.current as? Activity
    val dockPrefs = remember(context) { context.getSharedPreferences("navigation", 0) }
    val defaultKeys = listOf("门禁码", "课表")
    val migrationOrder = listOf("门禁码", "课表", "用水服务")
    var dockKeys by remember { mutableStateOf(dockPrefs.getString("dock_order", null)?.split(',')?.filter { it.isNotBlank() }
        ?.map { if (it == "考试安排" || it == "学习通通知") "学习通知" else it }?.distinct()?.take(3)
        ?: dockPrefs.getStringSet("dock", null)?.let { old -> migrationOrder.filter { it in old } } ?: defaultKeys) }
    val dockItems = remember(dockKeys) { dockKeys.mapNotNull { key ->
        when (key) { "门禁码" -> DockItem(Destination.Card, key); "课表" -> DockItem(Destination.Timetable, key); "用水服务" -> DockItem(Destination.Water, key); "宿舍电费" -> DockItem(Destination.Electricity, key); "校园卡充值" -> DockItem(Destination.Recharge, key)
            "消费记录" -> DockItem(Destination.Transactions, key)
            "后勤报修" -> DockItem(Destination.Repair, key)
            "请假申请" -> DockItem(Destination.Leave, key)
            "成绩查询" -> DockItem(Destination.Score, key)
            "学习通知" -> DockItem(Destination.Notices, key)
            else -> null
        }
    } + fixedDockItem }
    val route = entry?.destination?.route
    val repair = if (route == Destination.Repair.route && entry != null) {
        viewModel<RepairModel>(entry!!, key = "repair-" + account.account) {
            RepairModel(RepairApi(account, session.holder.name.orEmpty(), session.holder.studentNumber ?: account.account))
        }
    } else null
    val leave = if (route == Destination.Leave.route && entry != null) {
        viewModel<LeaveModel>(entry!!, key = "leave-" + account.account + "-" + session.generation) {
            LeaveModel(LeaveApi(account))
        }
    } else null
    val showDock = leave?.child != true && repair?.child != true && dockItems.any { it.destination.route == route }
    val bottomClearance = if (showDock) 100.dp else 0.dp
    val startRoute = androidx.compose.runtime.saveable.rememberSaveable { dockItems.first().destination.route }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            NavHost(nav, startDestination = startRoute, modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)), route = CampusGraph,
                enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
                composable(Destination.Card.route) { page ->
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
                            showBack = !dockKeys.contains("门禁码"), back = { nav.popBackStack() })
                    }
                }
                composable(Destination.Profile.route) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Profile(updates, bottomClearance, session.holder, onChangeLink,
                            { if (dockKeys.contains("用水服务")) nav.selectTab(Destination.Water) else nav.navigate(Destination.Water.route) { launchSingleTop = true } },
                            { if (dockKeys.contains("课表")) nav.selectTab(Destination.Timetable) else nav.navigate(Destination.Timetable.route) { launchSingleTop = true } },
                            { if (dockKeys.contains("门禁码")) nav.selectTab(Destination.Card) else nav.navigate(Destination.Card.route) { launchSingleTop = true } },
                            { if ("宿舍电费" in dockKeys) nav.selectTab(Destination.Electricity) else nav.openPage(Destination.Electricity) },
                            { if ("校园卡充值" in dockKeys) nav.selectTab(Destination.Recharge) else nav.openPage(Destination.Recharge) },
                            { if ("消费记录" in dockKeys) nav.selectTab(Destination.Transactions) else nav.openPage(Destination.Transactions) },
                            { if ("后勤报修" in dockKeys) nav.selectTab(Destination.Repair) else nav.openPage(Destination.Repair) },
                            { if ("请假申请" in dockKeys) nav.selectTab(Destination.Leave) else nav.openPage(Destination.Leave) },
                            { if ("成绩查询" in dockKeys) nav.selectTab(Destination.Score) else nav.openPage(Destination.Score) },
                            { if ("学习通知" in dockKeys) nav.selectTab(Destination.Notices) else nav.openPage(Destination.Notices) }, dockKeys) { selected ->
                                dockKeys = selected
                                dockPrefs.edit().putString("dock_order", selected.joinToString(",")).apply()
                            }
                    }
                }
                composable(Destination.Notices.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<NoticeModel>(graph, key = "notices-" + account.account + "-" + session.generation) {
                        NoticeModel(NoticeApi(account)) {
                            if (session.current === account) session.bind(null)
                        }
                    }
                    NoticeScreen(model, bottomClearance, !showDock) { nav.popBackStack() }
                }
                composable(Destination.Score.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<ScoreModel>(graph, key = "score-" + account.account + "-" + session.generation) {
                        val gateway = AcademicGateway(account)
                        val desktop = DesktopScores(account)
                        ScoreModel(ScoreApi(gateway::token, gateway::grades), desktop::load, desktop::loadExams) {
                            session.saveSession(account)
                        }
                    }
                    ScoreScreen(model, "成绩查询" !in dockKeys, bottomClearance) { nav.popBackStack() }
                }
                composable(Destination.Leave.route) {
                    leave?.let { LeaveScreen(it, !showDock, bottomClearance) { nav.popBackStack() } }
                }
                composable(Destination.Repair.route) {
                    repair?.let { RepairScreen(it, !showDock, bottomClearance) { nav.popBackStack() } }
                }
                composable(Destination.Transactions.route) {
                    TransactionsScreen(account, "消费记录" !in dockKeys, bottomClearance) { nav.popBackStack() }
                }
                composable(Destination.Recharge.route) { page ->
                    val graph = remember(page) { nav.getBackStackEntry(CampusGraph) }
                    val model = viewModel<RechargeModel>(graph, key = account.account) {
                        RechargeModel(RechargeApi(account)) {
                            if (session.current === account) session.bind(null)
                        }
                    }
                    RechargeScreen(model, "校园卡充值" !in dockKeys, bottomClearance) { nav.popBackStack() }
                }
                composable(Destination.Electricity.route) {
                    com.campusbox.hunau.feature.electricity.ElectricityScreen(account, "宿舍电费" !in dockKeys, bottomClearance) { nav.popBackStack() }
                }
                composable(Destination.Water.route) {
                    com.campusbox.hunau.feature.water.WaterScreen(account, session, showBack = !dockKeys.contains("用水服务")) { nav.popBackStack() }
                }
                composable(Destination.Timetable.route) {
                    val model = viewModel<TimetableViewModel> { TimetableViewModel(TimetableRepository(context, account.account), AcademicGateway(account)) {
                        if (session.current === account) {
                            android.widget.Toast.makeText(context, "请重新登录后再次导入课表", android.widget.Toast.LENGTH_LONG).show()
                            session.bind(null)
                        }
                    } }
                    Column(Modifier.fillMaxWidth()) { TimetableScreen(model, bottomClearance, showBack = !dockKeys.contains("课表")) { nav.popBackStack() } }
                }
            }
        }
        if (showDock) key(dockItems) {
            CampusDock(route, dockItems, nav::selectTab, backdrop, Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)))
        }
    }
    // Register after NavHost so tab history cannot consume the system back action.
    BackHandler(enabled = route != null) {
        if (leave?.child == true) {
            leave.back()
        } else if (repair?.child == true) {
            repair.back()
        } else if (showDock) {
            activity?.finish()
        } else if (!nav.popBackStack(Destination.Profile.route, false)) {
            nav.selectTab(Destination.Profile)
        }
    }
}


