package com.campusbox.hunau.ui


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens

@Composable
internal fun glassButtonColors() = ButtonDefaults.buttonColors(
    containerColor = Color.Transparent,
    contentColor = MaterialTheme.colorScheme.primary,
    disabledContainerColor = Color.Transparent
)

@Composable
internal fun Modifier.campusGlass(radius: Dp = 20.dp, pressSource: MutableInteractionSource? = null): Modifier {
    val shape = RoundedCornerShape(radius)
    val press = if (pressSource == null) Modifier else Modifier.campusButtonPress(pressSource, shape)
    val base = MaterialTheme.colorScheme.surface
    val gradient = listOf(Color.White, base, Color(0xFFCEE5D8))
    val backdrop = rememberCanvasBackdrop {
        drawRect(Brush.linearGradient(gradient))
    }
    var displacement by remember { mutableStateOf(Offset.Zero) }
    val follow by animateOffsetAsState(displacement, label = "玻璃跟随")
    return pointerInput(Unit) {
        val limit = 6.dp.toPx()
        try {
            awaitEachGesture {
                val down = awaitFirstDown(false, PointerEventPass.Initial)
                while (true) {
                    val touch = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == down.id && it.pressed } ?: break
                    val delta = (touch.position - down.position) * 0.16f
                    displacement = delta / (delta.getDistance() / limit).coerceAtLeast(1f)
                }
                displacement = Offset.Zero
            }
        } finally {
            displacement = Offset.Zero
        }
    }.graphicsLayer {
        translationX = follow.x
        translationY = follow.y
    }.then(press).drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            blur(3.dp.toPx())
            lens(6.dp.toPx(), 8.dp.toPx())
        },
        onDrawSurface = { drawRect(base.copy(alpha = 0.4f)) }
    )
}

@Composable
internal fun Modifier.campusGlassChoice(enabled: Boolean, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return campusGlass(16.dp, source)
        .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CampusGlassButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, compact: Boolean = false, checked: Boolean? = null
) {
    val active = checked == true
    val source = remember { MutableInteractionSource() }
    val ink = MaterialTheme.colorScheme.primary
    CompositionLocalProvider(LocalRippleConfiguration provides RippleConfiguration()) {
        Button(
            onClick = onClick, enabled = enabled, interactionSource = source,
            modifier = modifier.heightIn(min = if (compact) 48.dp else 52.dp)
                .campusGlass(48.dp, source).semantics { if (checked != null) selected = checked },
            border = if (active) BorderStroke(1.dp, ink) else null,
            colors = if (active) glassButtonColors().copy(containerColor = ink.copy(alpha = .10f)) else glassButtonColors(),
            contentPadding = PaddingValues(horizontal = if (compact && checked != null) 3.dp else 12.dp, vertical = 8.dp)
        ) {
            Text(label, style = if (compact && checked != null) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun CampusFilledButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    Button(
        onClick = onClick, enabled = enabled, interactionSource = source,
        modifier = modifier.heightIn(min = 48.dp).campusButtonPress(source, ButtonDefaults.shape),
        colors = colors, contentPadding = contentPadding, content = content
    )
}

@Composable
internal fun CampusActionButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, destructive: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    CampusFilledButton(
        onClick = onClick, enabled = enabled, modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (destructive) scheme.error else CampusActionGreen,
            contentColor = if (destructive) scheme.onError else Color.White
        )
    ) { Text(label, style = MaterialTheme.typography.titleMedium) }
}


internal val CampusActionGreen = Color(0xFF2E7D32)
