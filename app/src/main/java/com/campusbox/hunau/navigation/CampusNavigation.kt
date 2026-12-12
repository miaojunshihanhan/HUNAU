package com.campusbox.hunau.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*
import com.campusbox.hunau.feature.update.*
import com.campusbox.hunau.feature.payment.*
import com.campusbox.hunau.feature.timetable.*
import com.kyant.backdrop.backdrops.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Destination(val route: String) {
    Card("card"), Timetable("timetable"), Profile("profile")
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
        restoreState = true
    }
}

@Composable
internal fun CampusNavigation(account: com.campusbox.hunau.app.CampusSession, updates: Updates, session: com.campusbox.hunau.app.SessionStore, onChangeLink: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val backdrop = rememberLayerBackdrop()
    val context = LocalContext.current.applicationContext
    val route = entry?.destination?.route
    val showDock = dockItems.any { it.destination.route == route }
    val bottomClearance = if (showDock) 100.dp else 0.dp
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(MaterialTheme.colorScheme.surface)) {
            NavHost(nav, startDestination = Destination.Card.route, route = CampusGraph) {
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
                        PaymentScreen(model.state, model::refresh, bottomClearance)
                    }
                }
                composable(Destination.Profile.route) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Profile(updates, bottomClearance, session.holder, onChangeLink) { nav.navigate("water") { launchSingleTop = true } }
                    }
                }
                composable("water") {
                    com.campusbox.hunau.feature.water.WaterScreen(account, session) { nav.popBackStack() }
                }
                composable(Destination.Timetable.route) {
                    val model = viewModel<TimetableViewModel> { TimetableViewModel(TimetableRepository(context)) }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { TimetableScreen(model, bottomClearance) }
                }
            }
        }
        if (showDock) CampusDock(route, nav::selectTab, backdrop, Modifier.align(Alignment.BottomCenter))
    }
}
