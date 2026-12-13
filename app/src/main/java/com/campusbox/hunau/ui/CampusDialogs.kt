package com.campusbox.hunau.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@Composable
internal fun CampusGlassDialog(close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close) {
        Surface(
            modifier = Modifier.fillMaxWidth().imePadding().campusGlass(28.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = Color.Transparent,
            content = content
        )
    }
}

@Composable
internal fun CampusGlassAlertDialog(
    onDismissRequest: () -> Unit, title: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismissRequest, modifier = Modifier.campusGlass(28.dp),
        containerColor = Color.Transparent, titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = { ProvideTextStyle(MaterialTheme.typography.titleLarge, title) },
        text = text?.let { body -> @Composable {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge, body)
            }
        } },
        confirmButton = confirmButton, dismissButton = dismissButton
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CampusGlassDatePickerDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit
) {
    DatePickerDialog(
        modifier = Modifier.padding(horizontal = 12.dp).campusGlass(28.dp),
        colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
        onDismissRequest = onDismissRequest, confirmButton = confirmButton,
        dismissButton = dismissButton, content = content
    )
}
