package com.campusbox.hunau.ui.theme

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF165744), surface = Color(0xFFF7F9F5),
    background = Color(0xFFF7F9F5), onSurface = Color(0xFF14251E),
    onSurfaceVariant = Color(0xFF40564B)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HUNAUTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        typography = Typography,
        content = { CompositionLocalProvider(LocalRippleConfiguration provides null, content = content) }
    )
}
