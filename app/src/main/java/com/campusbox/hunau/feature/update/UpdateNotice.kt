package com.campusbox.hunau.feature.update

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.*

private fun Float.phase(start: Float, end: Float): Float {
    val x = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

@Composable
internal fun UpdateNotice(release: Release, dockBackdrop: Backdrop, onDismiss: () -> Unit,
                          onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val surface = MaterialTheme.colorScheme.surface.copy(alpha = .4f)
    val travel = with(LocalDensity.current) { 76.dp.toPx() }
    var progress by remember(release.tag) { mutableFloatStateOf(0f) }
    var ready by remember(release.tag) { mutableStateOf(false) }
    val drag = rememberDraggableState { delta ->
        progress = (progress - delta / travel).coerceIn(0f, 1f)
    }
    LaunchedEffect(release.tag) {
        animate(0f, 1f, animationSpec = tween(1420, easing = LinearEasing)) { value, _ ->
            progress = value
        }
        ready = true
    }
    Box(modifier.padding(horizontal = 24.dp).padding(bottom = 94.dp)
        .widthIn(max = 332.dp).fillMaxWidth().dropContour { progress }
        .graphicsLayer { alpha = progress.phase(.72f, .97f) }
        .drawBackdrop(backdrop = dockBackdrop, shape = { CircleShape },
            // The moving outline supplies the rim until it matches the final capsule.
            highlight = null,
            effects = {
                vibrancy()
                blur(8.dp.toPx())
                lens(24.dp.toPx(), 24.dp.toPx())
            },
            onDrawSurface = { drawRect(surface) })
        .draggable(drag, Orientation.Vertical, enabled = ready, onDragStopped = { velocity ->
            val close = progress < .60f || velocity > travel * 8f
            ready = false
            try {
                animate(progress, if (close) 0f else 1f,
                    animationSpec = tween(if (close) 510 else 320, easing = FastOutSlowInEasing)
                ) { value, _ -> progress = value }
                if (close) onDismiss()
            } finally { ready = true }
        })
        .clickable(interactionSource = null, indication = null, enabled = ready, onClick = onOpen)
        .heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text("检测到新版本 v" + release.tag.removePrefix("v") + " · 点击查看",
            Modifier.graphicsLayer { alpha = progress.phase(.76f, .94f) },
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun Modifier.dropContour(progress: () -> Float) = drawWithCache {
    val outline = Path()
    val cx = size.width / 2f
    val base = size.height + 6.dp.toPx()
    val dpScale = 1.dp.toPx()
    val stroke = Stroke(.95.dp.toPx(), cap = StrokeCap.Round)
    val glint = Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent),
        -52f * dpScale, 52f * dpScale)
    val fill = Brush.verticalGradient(listOf(Color(0xD9FFFFFF), Color(0x9BC5DED6), Color(0xDDF7FFFC)))
    onDrawWithContent {
        val p = progress()
        if (p >= 1f) {
            drawContent()
            drawRoundRect(Color.White, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f), alpha = .68f, style = stroke)
            return@onDrawWithContent
        }
        val rise = p.phase(.06f, .61f)
        val spread = p.phase(.32f, .97f)
        val pinch = p.phase(.26f, .57f)
        val relax = p.phase(.57f, .76f)
        val initial = 2.5f * dpScale * (p.phase(0f,.07f) - p.phase(.07f,.17f))
        val radius = size.height / 2f
        val w = minOf(cx, 36f * dpScale)
        val half = w * (.85f + .15f * rise) + (cx - w) * spread * spread
        val crown = 5f * dpScale * (p.phase(.38f,.65f) - p.phase(.65f,.93f))
        val top = base - base * rise - crown + initial
        val bottom = base - 6f * dpScale * p.phase(.46f,.87f) -
            10f * dpScale * (p.phase(.28f,.57f) - relax)
        val h = (bottom - top).coerceAtLeast(0f)
        val r = minOf(half, h / 2f)
        val mid = top + h / 2f
        val tip = (base - bottom) * (1f - relax)
        val contact = (1f - pinch) * half * (.23f + .74f * (1f - p.phase(.08f,.32f)))
        val foot = bottom + tip
        val shoulder = maxOf(minOf(contact,half), half - r + r * .25f * (1f - relax))
        val k = .552285f
        outline.reset()
        // Mirror two cubic profiles. At pinch the contact endpoints meet;
        // their tangents then flatten as the last cusp retracts.
        fun side(sign: Float) {
            val x = cx + half * sign
            val inset = x - sign * r
            outline.moveTo(cx, top)
            outline.lineTo(inset, top)
            outline.cubicTo(inset + sign * k * r, top, x, mid - k * h / 2f, x, mid)
            val end = cx + shoulder * sign
            val under = bottom - r * .32f * (1f - relax)
            outline.cubicTo(x, mid + k * h / 2f,
                end + sign * k * (half - shoulder), under, end, under)
            val neck = cx + sign * contact
            outline.cubicTo(end - sign * (shoulder - contact) * .70f, under,
                neck + sign * (shoulder - contact) * .12f * relax, foot - tip * .52f, neck, foot)
        }
        // Trace the second half backwards so the transparent glass has no seam.
        val left = cx - half
        val under = bottom - r * .32f * (1f - relax)
        val delta = shoulder - contact
        val end = cx - shoulder
        val neck = cx - contact
        if (h > 0f) {
            side(1f)
            outline.lineTo(neck, foot)
            outline.cubicTo(neck - delta * .12f * relax, foot - tip * .52f,
                end + delta * .70f, under, end, under)
            outline.cubicTo(end - k * (half - shoulder), under, left, mid + k * h / 2f, left, mid)
            outline.cubicTo(left, mid - k * h / 2f, left + r - k * r, top, left + r, top)
            outline.close()
        } else {
            outline.moveTo(cx - w, base)
            outline.cubicTo(cx - w * .4f, base, cx - w * .45f, top, cx, top)
            outline.cubicTo(cx + w * .45f, top, cx + w * .4f, base, cx + w, base)
        }
        val visible = p.phase(0f,.11f)
        // Mask the fixed lens until the moving top and bottom fit inside it.
        val glass = p.phase(.72f, .97f)
        drawPath(outline, fill, alpha = visible * (1f - glass))
        if (glass > 0f) clipPath(outline) {
            this@onDrawWithContent.drawContent()
        }
        val rim = visible
        drawPath(outline, Color.White, alpha = .68f * rim, style = stroke)
        val lightX = size.width * (.27f + .64f * p.phase(.14f, .99f))
        translate(lightX, 0f) {
            outline.translate(androidx.compose.ui.geometry.Offset(-lightX, 0f))
            drawPath(outline, glint, alpha = rim, style = stroke)
        }
    }
}
