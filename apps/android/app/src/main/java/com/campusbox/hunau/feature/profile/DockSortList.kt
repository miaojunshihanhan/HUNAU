package com.campusbox.hunau.feature.profile

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun DockSortList(visible: List<String>, selected: List<String>, onChange: (List<String>) -> Unit) {
    val current by rememberUpdatedState(selected)
    val update by rememberUpdatedState(onChange)
    var held by remember { mutableStateOf<String?>(null) }
    var top by remember { mutableFloatStateOf(0f) }
    val height = 56.dp
    Box(Modifier.fillMaxWidth().height(height * visible.size)) {
        visible.forEachIndexed { index, title -> key(title) {
            val y by animateDpAsState(height * index, label = "排序让位")
            if (title != held) {
                Row(Modifier.offset(y = y).height(height).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (title in selected) "☰" else "", Modifier.width(36.dp))
                    Text(title, Modifier.weight(1f))
                    Switch(title in selected, { checked ->
                        update(if (checked) current + title else current - title)
                    }, enabled = held == null && (title in selected || selected.size < 3),
                        modifier = Modifier.semantics { contentDescription = title })
                }
            }
        } }
        // This hit region stays mounted as rows change order. Switches are outside it.
        Box(Modifier.fillMaxSize().padding(end = 56.dp).pointerInput(Unit) {
            val row = height.toPx()
            var before = emptyList<String>()
            detectDragGesturesAfterLongPress(
                onDragStart = { point ->
                    val index = (point.y / row).toInt()
                    held = current.getOrNull(index)
                    before = current
                    top = index * row
                },
                onDrag = { change, delta ->
                    held?.let { title ->
                        change.consume()
                        top += delta.y
                        val target = (top / row).roundToInt().coerceIn(before.indices)
                        val order = before.toMutableList()
                        order.remove(title)
                        order.add(target, title)
                        if (current != order) update(order)
                    }
                },
                onDragEnd = { held = null },
                onDragCancel = {
                    if (held != null) update(before)
                    held = null
                }
            )
        })
        held?.let { title ->
            Row(Modifier.offset { IntOffset(0, top.roundToInt()) }.fillMaxWidth().height(height)
                .background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
                Text("☰", Modifier.width(36.dp))
                Text(title, Modifier.weight(1f))
                Switch(true, null)
            }
        }
    }
}
