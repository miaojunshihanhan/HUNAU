package com.campusbox.hunau.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.Color

@Composable
internal fun CampusRecordTabs(folders: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val position by animateFloatAsState(selected.toFloat(), tween(200), label = "记录状态")
    Row(
        Modifier.fillMaxWidth().campusGlass(48.dp)
            .background(colors.surface.copy(alpha = .78f), CircleShape)
            .padding(4.dp).height(IntrinsicSize.Min).selectableGroup()
            .drawBehind {
                val width = size.width / folders.size
                val index = if (layoutDirection == LayoutDirection.Ltr) position else folders.lastIndex - position
                drawRoundRect(colors.primary.copy(alpha = .12f), Offset(width * index, 0f),
                    Size(width, size.height), CornerRadius(size.height / 2))
            }
    ) {
        folders.forEachIndexed { index, folder ->
            val active = selected == index
            val ink by animateColorAsState(
                if (active) colors.primary else colors.onSurfaceVariant, tween(200), label = folder
            )
            Box(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(CircleShape)
                    .selectable(active, enabled = enabled, role = Role.Tab) { onSelect(index) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(folder, color = ink, style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun CampusRecordSummary(category: String, status: String, title: String, info: String, time: String,
    modifier: Modifier = Modifier, statusColor: Color = MaterialTheme.colorScheme.primary,
    actions: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().campusGlass().then(modifier).padding(18.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(category,Modifier.weight(1f),style = MaterialTheme.typography.labelLarge)
            Text(status,color = statusColor,style = MaterialTheme.typography.labelLarge)
        }
        Text(title,style = MaterialTheme.typography.titleMedium,maxLines = 3,overflow = TextOverflow.Ellipsis)
        Caption(info)
        Caption(time)
        actions?.invoke()
    }
}

@Composable
private fun Caption(text: String) {
    if (text.isNotBlank()) Text(text,style = MaterialTheme.typography.bodyMedium,color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CampusResultBadge(label: String, success: Boolean) {
    val ink = if (success) Color(0xFF137333) else Color(0xFFB3261E)
    Surface(shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, ink),
        color = if (success) Color(0xFFE6F4EA) else Color(0xFFFCE8E6)) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            color = ink, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun CampusRecordDetails(
    category: String, status: String, title: String, statusColor: Color,
    radius: Dp = 20.dp,
    scrollState: ScrollState? = null,
    statusContent: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val frame = Modifier.fillMaxWidth().campusGlass(radius).padding(16.dp)
    Column(
        modifier = if (scrollState == null) frame else frame.verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            Text(category,Modifier.weight(1f),color = MaterialTheme.colorScheme.primary)
            if (statusContent == null) Text(status,color = statusColor,fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            statusContent?.invoke()
        }
        content()
    }
}
