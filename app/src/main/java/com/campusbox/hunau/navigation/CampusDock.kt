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
internal val dockItems = listOf(DockItem(Destination.Card, "门禁码"), DockItem(Destination.Timetable, "课表"), DockItem(Destination.Profile, "更多"))

@Composable
internal fun CampusDock(route: String?, select: (Destination) -> Unit, backdrop: Backdrop, modifier: Modifier) {
    val selectedIndex by rememberUpdatedState(dockItems.indexOfFirst { it.destination.route == route })
    LiquidBottomTabs(
        selectedTabIndex = { selectedIndex },
        onTabSelected = { select(dockItems[it].destination) },
        backdrop = backdrop,
        tabsCount = dockItems.size,
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f),
        modifier = modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)
            .widthIn(max = 360.dp).fillMaxWidth((dockItems.size * 0.25f).coerceAtMost(1f))
    ) {
        dockItems.forEachIndexed { index, item ->
            LiquidBottomTab(onClick = { select(item.destination) },
                modifier = Modifier.semantics { selected = index == selectedIndex }) {
                Text(item.label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
