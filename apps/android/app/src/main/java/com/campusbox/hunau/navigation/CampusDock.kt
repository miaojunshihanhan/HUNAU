package com.campusbox.hunau.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.catalog.components.*

internal data class DockItem(val destination: Destination, val label: String)
internal val fixedDockItem = DockItem(Destination.Profile, Destination.Profile.shortTitle)
internal val defaultDockItems = Destination.defaults.map { DockItem(it, it.shortTitle) }

@Composable
internal fun CampusDock(route: String?, select: (Destination) -> Unit, backdrop: Backdrop, modifier: Modifier) =
    CampusDock(route, defaultDockItems + fixedDockItem, select, backdrop, modifier)

@Composable
internal fun CampusDock(route: String?, items: List<DockItem>, select: (Destination) -> Unit, backdrop: Backdrop, modifier: Modifier) {
    val selectedIndex by rememberUpdatedState(items.indexOfFirst { it.destination.route == route })
    var pending by remember(route, items) { mutableStateOf<Int?>(null) }
    LiquidBottomTabs(
        selectedTabIndex = { pending ?: selectedIndex },
        onTabSelected = { pending = it },
        onIndicatorArrived = { index ->
            if (pending == index && index != selectedIndex) select(items[index].destination)
        },
        backdrop = backdrop,
        tabsCount = items.size,
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f),
        modifier = modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)
            .widthIn(max = 360.dp).fillMaxWidth((items.size * 0.25f).coerceAtMost(1f))
    ) {
        items.forEachIndexed { index, item ->
            LiquidBottomTab(onClick = { pending = index },
                modifier = Modifier.semantics { selected = index == selectedIndex }) {
                Text(item.label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
