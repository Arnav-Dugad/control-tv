package com.controltv.remote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

/** 1 while the TV is on, 0 while it is off. In between, the picture is a line of light, as on a tube television. */
@Composable
fun rememberFold(off: Boolean): Animatable<Float, AnimationVector1D> {
    val fold = remember { Animatable(if (off) 0f else 1f) }
    val haptics = rememberHaptics()
    LaunchedEffect(off) {
        if (off && fold.value > 0f) {
            fold.animateTo(LINE, tween(240, easing = CubicBezierEasing(0.6f, 0f, 0.9f, 0.4f)))
            haptics.tick()
            fold.animateTo(0f, tween(420, easing = FastOutSlowInEasing))
        } else if (!off && fold.value < 1f) {
            fold.animateTo(LINE, tween(260, easing = FastOutSlowInEasing))
            haptics.tick()
            fold.animateTo(1f, tween(520, easing = CubicBezierEasing(0.1f, 0.8f, 0.2f, 1f)))
        }
    }
    return fold
}

private const val LINE = 0.4f

/** Above [LINE] the picture opens and closes vertically; below it, the remaining line runs out from the middle. */
fun Modifier.folding(fold: Animatable<Float, AnimationVector1D>) = drawWithContent {
    val at = fold.value
    if (at >= 1f) { drawContent(); return@drawWithContent }
    if (at <= 0f) return@drawWithContent
    val open = ((at - LINE) / (1f - LINE)).coerceIn(0f, 1f)
    val length = (at / LINE).coerceIn(0f, 1f)
    if (open > 0f) scale(1f, open.coerceAtLeast(0.004f)) {
        this@drawWithContent.drawContent()
        drawRect(Color.White, alpha = (1f - open) * 0.85f)
    }
    val bright = (1f - open) * length.coerceAtLeast(0.25f)
    val width = size.width * length
    val left = (size.width - width) / 2
    val thick = 3.dp.toPx() + size.height * open * 0.02f
    val halo = 46.dp.toPx()
    // Its glow, a circle of light pressed flat.
    if (width > 1f) scale(1f, 2 * halo / width.coerceAtLeast(1f)) {
        drawCircle(Brush.radialGradient(listOf(Tone.Light.copy(alpha = 0.6f * bright), Color.Transparent), center, width * 0.56f), width * 0.56f)
    }
    drawRoundRect(Color.White.copy(alpha = bright.coerceIn(0f, 1f)), Offset(left, center.y - thick / 2), Size(width, thick), CornerRadius(thick / 2))
}
