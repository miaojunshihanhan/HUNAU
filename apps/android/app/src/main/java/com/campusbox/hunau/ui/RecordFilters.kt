package com.campusbox.hunau.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.R

// Keep headers in place. On short screens let the empty item scroll below them.
internal fun recordSpacing(empty: Boolean, gap: androidx.compose.ui.unit.Dp = 12.dp): Arrangement.Vertical {
    if (!empty) return Arrangement.spacedBy(gap)
    return object : Arrangement.Vertical {
        override val spacing = gap
        override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
            var next = 0
            sizes.forEachIndexed { index, height ->
                outPositions[index] = if (index == sizes.lastIndex) maxOf(next, (totalSize - height) / 2) else next
                next += height + gap.roundToPx()
            }
        }
    }
}

@Composable
internal fun RecordEmpty(icon: Int, label: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> RecordFilter(title: String, current: T, defaults: T, apply: (T) -> Unit,
    fields: @Composable (T, (T) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val active = current != defaults
    CampusIconAction(if (active) "$title，已筛选" else title, { open = true }) {
        BadgedBox(badge = { if (active) Badge() }) {
            Icon(painterResource(R.drawable.ic_filter), null, Modifier.size(24.dp))
        }
    }
    if (open) {
        var draft by remember { mutableStateOf(current) }
        CampusGlassAlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton({ draft = defaults }) { Text("重置") }
                    TextButton({ apply(draft); open = false }) { Text("应用筛选") }
                }
            },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    fields(draft) { draft = it }
                }
            }
        )
    }
}

@Composable
internal fun FilterOptions(title: String, options: Map<String, String>, selected: String, choose: (String) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            FilterChip(selected == key, { choose(key) }, { Text(label, style = MaterialTheme.typography.bodyLarge) },
                colors = campusChoiceColors())
        }
    }
}


@Composable
internal fun campusChoiceColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = CampusActionGreen,
    selectedLabelColor = androidx.compose.ui.graphics.Color.White
)
