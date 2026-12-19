package com.campusbox.hunau.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun CampusStatusText(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Text(text, color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.End)
}

@Composable
internal fun CampusSection(title: String,content: @Composable ColumnScope.() -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title,style = MaterialTheme.typography.titleMedium,fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
internal fun CampusInfoRow(label: String, value: String, color: Color? = null, long: Boolean = false) {
    if (value.isBlank()) return
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    if (long) {
        Text(label,style = MaterialTheme.typography.labelLarge,color = labelColor)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    } else Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label,Modifier.weight(.35f),color = labelColor,style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(.65f),contentAlignment = Alignment.CenterEnd) {
            SelectionContainer {
                if (color != null) CampusStatusText(value, color)
                else Text(value, textAlign = TextAlign.End, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
