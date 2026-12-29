package com.controltv.remote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.controltv.remote.scrcpy.AppPicture
import com.controltv.remote.scrcpy.TvApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** An app that was tapped at [from] and is now opening on the TV. */
class Opening(val app: TvApp, val picture: AppPicture?, val from: Rect, val alreadyOpen: Boolean)

/**
 * The app's artwork leaves its tile, becomes the TV's screen, and opens onto the app itself once the TV shows it.
 * [arrived] tells whether the TV's picture has changed since the tap.
 */
@Composable
fun Flight(opening: Opening, stage: () -> Rect, live: Boolean, arrived: () -> Boolean, onDone: () -> Unit) {
    val way = remember(opening) { Animatable(0f) }
    val fade = remember(opening) { Animatable(1f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(opening) {
        way.animateTo(1f, spring(0.78f, 260f))
        if (live) { withTimeoutOrNull(3500) { while (!opening.alreadyOpen && !arrived()) delay(50) }; delay(450) }
        fade.animateTo(0f, tween(420))
        onDone()
    }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.onScreen().topLeft }.layout { measurable, c ->
            val r = opening.from.translate(-origin).toward(stage(), way.value)
            val placed = measurable.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1)))
            layout(c.maxWidth, c.maxHeight) { placed.place(r.left.roundToInt(), r.top.roundToInt()) }
        }.graphicsLayer {
            alpha = fade.value
            val zoom = 1f + 0.06f * (1f - fade.value)
            scaleX = zoom; scaleY = zoom
        }.clip(RoundedCornerShape(26.dp)),
    ) { AppFace(opening.app, opening.picture) }
}
