package com.campusbox.hunau.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance

@Composable
internal fun Modifier.campusButtonPress(source: MutableInteractionSource, shape: Shape): Modifier {
    val depth = remember(source) { Animatable(0f) }
    LaunchedEffect(source) {
        source.interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> depth.animateTo(1f, tween(85))
                is PressInteraction.Release -> {
                    // Scroll containers can deliver press and release in the same frame.
                    if (depth.value < 1f) depth.animateTo(1f, tween((65 * (1f - depth.value)).toInt()))
                    depth.animateTo(0f, spring(dampingRatio = .48f, stiffness = 520f))
                }
                is PressInteraction.Cancel -> depth.animateTo(0f, tween(100))
            }
        }
    }
    return graphicsLayer {
        scaleX = 1f - .04f * depth.value
        scaleY = scaleX
    }.innerShadow(shape) {
        radius = 7.dp.toPx()
        spread = 1.dp.toPx()
        offset = androidx.compose.ui.geometry.Offset(0f, 3.dp.toPx())
        alpha = .32f * depth.value.coerceIn(0f, 1f)
    }
}

@Composable
internal fun CampusPressTarget(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // Reserve the touch target outside the shadow, which follows the visible outline.
    Box(modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center,
        propagateMinConstraints = true) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified, content = content)
    }
}

@Composable
internal fun CampusOutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    CampusPressTarget(modifier) {
        OutlinedButton(
            onClick = onClick, enabled = enabled, interactionSource = source,
            modifier = Modifier.campusButtonPress(source, ButtonDefaults.outlinedShape),
            content = content
        )
    }
}
