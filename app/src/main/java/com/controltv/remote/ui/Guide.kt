package com.controltv.remote.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private class Scene(val title: String, val body: String, val length: Int, val draw: DrawScope.(Float) -> Unit)

private val Scenes = listOf(
    Scene("Swipe to move", "Tap Buttons on the remote to change the pad. Then swipe, or steer a pointer like on a laptop.", 4600) { swipeScene(it) },
    Scene("Pinch to look closer", "Two fingers enlarge the TV's picture. Slide to look around, and tap to touch the TV.", 4200) { pinchScene(it) },
    Scene("Slide to any moment", "Drag the bar under what is playing. Tap the card to open it in full.", 4200) { seekScene(it) },
    Scene("Make it yours", "In More, arrange the buttons as you like, or move everything within reach of one thumb.", 4600) { arrangeScene(it) },
)

/** A short film: the TV comes on, then each gesture plays by itself until the viewer moves on. */
@Composable
fun Guide(last: String, onDone: () -> Unit) {
    var opened by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val light = remember { Animatable(0f) }
    val still = remember { !ValueAnimator.areAnimatorsEnabled() }
    LaunchedEffect(Unit) {
        delay(350)
        launch { delay(420); haptics.tick(); delay(560); haptics.done() }
        light.animateTo(1f, tween(2300, easing = LinearEasing))
        delay(if (still) 1600 else 900)
        opened = true
    }
    BackHandler(onBack = onDone)
    Box(Modifier.fillMaxSize().onTop().background(Tone.Room)) {
        AnimatedContent(opened, transitionSpec = { fadeIn(tween(600, 150)) togetherWith fadeOut(tween(350)) }, label = "guide") { open ->
            if (!open) Title(light.value) { opened = true } else Scenes(last, still, onDone)
        }
    }
}

/** A dot of light becomes a line, the line opens into a screen, and the name is on it. */
@Composable
private fun Title(at: Float, onSkip: () -> Unit) {
    fun part(from: Float, to: Float) = FastOutSlowInEasing.transform(((at - from) / (to - from)).coerceIn(0f, 1f))
    val line = part(0.02f, 0.3f)
    val open = part(0.3f, 0.62f)
    val words = part(0.55f, 0.9f)
    Box(
        Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClickLabel = "Continue", onClick = onSkip).drawBehind {
            val w = minOf(size.width * 0.8f, size.height * 1.1f)
            val h = maxOf(w * 9 / 16 * open, 3.dp.toPx())
            val glow = size.maxDimension * 0.62f
            drawCircle(Brush.radialGradient(listOf(Ambient.Idle.copy(alpha = 0.55f * open + 0.12f * line), Color.Transparent), center, glow), glow)
            val at0 = Offset(center.x - w * line / 2, center.y - h / 2)
            drawRoundRect(
                Brush.linearGradient(listOf(androidx.compose.ui.graphics.lerp(Color.White, Color(0xFF14545A), open), androidx.compose.ui.graphics.lerp(Color.White, Color(0xFF0B2B34), open)), at0, at0 + Offset(w, h)),
                at0, Size(w * line, h), CornerRadius(minOf(h / 2, 20.dp.toPx())),
            )
        },
        Alignment.Center,
    ) {
        Column(Modifier.graphicsLayer { alpha = words; translationY = (1f - words) * 14.dp.toPx() }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            Text("Control TV", style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.made_by), color = Tone.Light, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Scenes(last: String, still: Boolean, onDone: () -> Unit) {
    val pager = rememberPagerState { Scenes.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.55f).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Scenes.indices.forEach { i ->
                    val width by animateDpAsState(if (i == pager.currentPage) 26.dp else 8.dp, spring(0.7f, 400f), label = "dot")
                    Box(Modifier.size(width, 8.dp).clip(CircleShape).background(if (i <= pager.currentPage) Tone.Light else Tone.Rim))
                }
            }
            if (pager.currentPage < Scenes.lastIndex) Text(
                "Skip", Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onDone).padding(horizontal = 14.dp, vertical = 14.dp),
                color = Tone.Muted, style = MaterialTheme.typography.labelLarge,
            )
        }
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            val scene = Scenes[page]
            val time = remember { Animatable(0f) }
            val here = pager.settledPage == page
            LaunchedEffect(here) {
                time.snapTo(0f)
                if (still) time.snapTo(0.55f) // one telling moment instead of a film
                else if (here) while (true) { time.snapTo(0f); time.animateTo(1f, tween(scene.length, easing = LinearEasing)); delay(350) }
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val film = @Composable { m: Modifier -> Canvas(m) { val s = this; scene.draw(s, time.value) } }
                val words = @Composable { m: Modifier ->
                    Column(m, Arrangement.spacedBy(10.dp)) {
                        Text(scene.title, style = MaterialTheme.typography.displaySmall)
                        Text(scene.body, color = Tone.Muted, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (maxWidth > maxHeight) Row(Modifier.fillMaxSize().padding(horizontal = 26.dp), Arrangement.spacedBy(26.dp), Alignment.CenterVertically) { film(Modifier.weight(1f).fillMaxHeight()); words(Modifier.weight(1f)) }
                else Column(Modifier.fillMaxSize().padding(horizontal = 26.dp)) { film(Modifier.fillMaxWidth().weight(1f)); words(Modifier.fillMaxWidth().padding(top = 18.dp)) }
            }
        }
        val end = pager.currentPage == Scenes.lastIndex
        PrimaryButton(if (end) last else "Next", Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 26.dp, vertical = 18.dp)) {
            if (end) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1, animationSpec = spring(0.9f, 220f)) }
        }
    }
}

// ---- What the scenes are drawn with. Everything is measured in a stage of 300 by 340, centred in the space there is.

private inline fun DrawScope.stage(draw: DrawScope.(u: Float, o: Offset) -> Unit) {
    val u = minOf(size.width / 300f, size.height / 340f)
    draw(u, Offset((size.width - 300 * u) / 2, (size.height - 340 * u) / 2))
}

/** Eases from 0 to 1 between two moments of a scene. */
private fun Float.between(from: Float, to: Float) = FastOutSlowInEasing.transform(((this - from) / (to - from)).coerceIn(0f, 1f))

private fun DrawScope.finger(at: Offset, u: Float, down: Float) {
    if (down <= 0f) return
    drawCircle(Color.White.copy(alpha = 0.16f * down), 25 * u, at)
    drawCircle(Color.White.copy(alpha = 0.92f * down), (13 + 4 * (1 - down)) * u, at)
}

private val Posters = listOf(Color(0xFFE07A5F), Color(0xFF3D8C95), Color(0xFFE9B44C), Color(0xFF6D597A), Color(0xFF4F9D69), Color(0xFFB5536A))

private fun DrawScope.tv(u: Float, at: Rect, inside: DrawScope.() -> Unit) {
    val glow = at.width * 0.58f
    drawCircle(Brush.radialGradient(listOf(Ambient.Idle.copy(alpha = 0.45f), Color.Transparent), at.center, glow), glow, at.center)
    val screen = Path().apply { addRoundRect(RoundRect(at, CornerRadius(16 * u))) }
    drawPath(screen, Color(0xFF0B2B34))
    clipPath(screen) { inside() }
    drawPath(screen, Color.White.copy(alpha = 0.16f), style = Stroke(1.5f * u))
}

/** Three posters on the TV; the chosen one follows the finger on the pad below. */
private fun DrawScope.swipeScene(t: Float) = stage { u, o ->
    val screen = Rect(o + Offset(30 * u, 6 * u), Size(240 * u, 135 * u))
    val first = t.between(0.16f, 0.32f); val second = t.between(0.46f, 0.62f); val tap = t.between(0.8f, 0.84f) - t.between(0.86f, 0.94f)
    val chosen = first + second
    tv(u, screen) {
        repeat(3) { i ->
            val near = (1f - kotlin.math.abs(chosen - i)).coerceIn(0f, 1f)
            val side = 62 * u * (1f + 0.14f * near + if (i == 2) 0.1f * tap else 0f)
            val c = Offset(screen.left + (46 + 74 * i) * u, screen.center.y)
            val box = Rect(c - Offset(side / 2, side * 0.68f), Size(side, side * 1.36f))
            drawRoundRect(Posters[i].copy(alpha = 0.55f + 0.45f * near), box.topLeft, box.size, CornerRadius(9 * u))
            if (near > 0.02f) drawRoundRect(Tone.LightHigh.copy(alpha = near), box.topLeft, box.size, CornerRadius(9 * u), style = Stroke(3 * u))
        }
    }
    val pad = Rect(o + Offset(75 * u, 178 * u), Size(150 * u, 150 * u))
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.06f)), pad.top, pad.bottom), pad.topLeft, pad.size, CornerRadius(34 * u))
    val from = pad.center - Offset(42 * u, 0f); val to = pad.center + Offset(42 * u, 0f)
    val at = if (t < 0.4f) lerp(from, to, first) else if (t < 0.7f) lerp(from, to, second) else pad.center
    val down = if (t < 0.4f) t.between(0.08f, 0.14f) - t.between(0.33f, 0.38f) else if (t < 0.7f) t.between(0.41f, 0.45f) - t.between(0.63f, 0.68f) else t.between(0.74f, 0.8f) - t.between(0.88f, 0.95f)
    drawCircle(Brush.radialGradient(listOf(Tone.Light.copy(alpha = 0.4f * down), Color.Transparent), at, 60 * u), 60 * u, at)
    finger(at, u, down)
}

/** Two fingers part, and a corner of the picture fills the screen. */
private fun DrawScope.pinchScene(t: Float) = stage { u, o ->
    val screen = Rect(o + Offset(4 * u, 78 * u), Size(292 * u, 164 * u))
    val zoom = t.between(0.16f, 0.42f) - t.between(0.86f, 0.99f)
    val slide = t.between(0.55f, 0.72f)
    val centre = screen.center
    val moved = Offset(-70 * u * slide * zoom, 0f)
    tv(u, screen) {
        scale(1f + 1.3f * zoom, centre) {
            repeat(6) { i ->
                val at = screen.topLeft + Offset((18 + 90 * (i % 3)) * u, (16 + 70 * (i / 3)) * u) + moved
                drawRoundRect(Posters[i], at, Size(78 * u, 46 * u), CornerRadius(7 * u))
                drawRoundRect(Color.White.copy(alpha = 0.75f), at + Offset(0f, 52 * u), Size((38 + 9 * (i % 3)) * u, 4 * u), CornerRadius(2 * u))
            }
        }
    }
    val down = t.between(0.06f, 0.14f) - t.between(0.42f, 0.48f)
    val apart = (16 + 52 * t.between(0.16f, 0.42f)) * u
    finger(centre + Offset(-apart, apart * 0.55f), u, down); finger(centre + Offset(apart, -apart * 0.55f), u, down)
    finger(centre + Offset((40 - 80 * slide) * u, 20 * u), u, t.between(0.49f, 0.55f) - t.between(0.72f, 0.78f))
}

/** The bar swells under the finger, and the film runs along with it. */
private fun DrawScope.seekScene(t: Float) = stage { u, o ->
    val screen = Rect(o + Offset(30 * u, 14 * u), Size(240 * u, 135 * u))
    val at = 0.18f + 0.56f * t.between(0.2f, 0.62f) - 0.18f * t.between(0.66f, 0.78f)
    tv(u, screen) {
        // The sun crosses the sky with the film.
        val sun = Offset(screen.left + screen.width * at, screen.bottom - screen.height * (0.12f + 0.62f * sin(at * PI).toFloat()))
        drawCircle(Brush.radialGradient(listOf(Tone.Candle.copy(alpha = 0.7f), Color.Transparent), sun, 90 * u), 90 * u, sun)
        drawCircle(Tone.Candle, 17 * u, sun)
        val hills = Path().apply {
            moveTo(screen.left, screen.bottom); lineTo(screen.left, screen.bottom - 34 * u)
            cubicTo(screen.left + 70 * u, screen.bottom - 74 * u, screen.left + 110 * u, screen.bottom - 6 * u, screen.left + 170 * u, screen.bottom - 38 * u)
            cubicTo(screen.left + 200 * u, screen.bottom - 54 * u, screen.right - 20 * u, screen.bottom - 44 * u, screen.right, screen.bottom - 26 * u); lineTo(screen.right, screen.bottom); close()
        }
        drawPath(hills, Color(0xFF06191E))
    }
    val card = Rect(o + Offset(10 * u, 196 * u), Size(280 * u, 112 * u))
    drawRoundRect(Color.White.copy(alpha = 0.1f), card.topLeft, card.size, CornerRadius(26 * u))
    drawRoundRect(Posters[1], card.topLeft + Offset(14 * u, 14 * u), Size(44 * u, 44 * u), CornerRadius(11 * u))
    drawRoundRect(Color.White.copy(alpha = 0.9f), card.topLeft + Offset(72 * u, 24 * u), Size(104 * u, 8 * u), CornerRadius(4 * u))
    drawRoundRect(Color.White.copy(alpha = 0.4f), card.topLeft + Offset(72 * u, 40 * u), Size(66 * u, 6 * u), CornerRadius(3 * u))
    val down = t.between(0.1f, 0.18f) - t.between(0.8f, 0.88f)
    val thick = (4 + 8 * down) * u
    val left = card.left + 22 * u; val wide = card.width - 44 * u; val y = card.bottom - 25 * u
    drawLine(Color.White.copy(alpha = 0.22f), Offset(left, y), Offset(left + wide, y), thick, StrokeCap.Round)
    drawLine(Tone.Light, Offset(left, y), Offset(left + wide * at, y), thick, StrokeCap.Round)
    finger(Offset(left + wide * at, y), u, down.coerceAtLeast(0.35f))
}

/** One key is lifted to another place while the others make room; then everything moves toward the thumb. */
private fun DrawScope.arrangeScene(t: Float) = stage { u, o ->
    val move = t.between(0.18f, 0.42f)
    val hand = t.between(0.62f, 0.78f)
    val shrink = 1f - 0.24f * hand
    val body = Rect(o + Offset(40 * u, 4 * u), Size(220 * u, 332 * u))
    drawRoundRect(Color.White.copy(alpha = 0.07f), body.topLeft, body.size, CornerRadius(34 * u))
    drawRoundRect(Color.White.copy(alpha = 0.14f), body.topLeft, body.size, CornerRadius(34 * u), style = Stroke(1.5f * u))
    scale(shrink, Offset(body.right - 14 * u, body.bottom - 14 * u)) {
        val pad = Offset(body.center.x, body.top + 98 * u)
        drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.07f)), pad.y - 64 * u, pad.y + 64 * u), 64 * u, pad)
        drawCircle(Tone.Light, 23 * u, pad)
        fun cell(i: Int) = Offset(body.left + (18 + 47 * (i % 4)) * u, body.top + (194 + 60 * (i / 4)) * u)
        val side = Size(42 * u, 50 * u)
        for (i in 0..7) {
            // Key 6 goes to place 1; those between step one place on.
            if (i == 6) continue
            val at = if (i in 1..5) lerp(cell(i), cell(i + 1), move) else cell(i)
            drawRoundRect(Color.White.copy(alpha = 0.16f), at, side, CornerRadius(14 * u))
            drawCircle(Color.White.copy(alpha = 0.75f), 7 * u, at + Offset(21 * u, 25 * u))
        }
        val lift = t.between(0.08f, 0.16f) - t.between(0.44f, 0.5f)
        val at = lerp(cell(6), cell(1), move)
        scale(1f + 0.14f * lift, at + Offset(21 * u, 25 * u)) {
            drawRoundRect(androidx.compose.ui.graphics.lerp(Color(0xFF2A4147), Tone.Light, 0.35f + 0.65f * lift.coerceIn(0f, 1f)), at, side, CornerRadius(14 * u))
            drawCircle(Tone.OnLight, 7 * u, at + Offset(21 * u, 25 * u))
        }
        finger(at + Offset(30 * u, 38 * u), u, lift)
    }
}
