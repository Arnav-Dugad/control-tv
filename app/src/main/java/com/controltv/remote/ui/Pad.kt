package com.controltv.remote.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.PadMode
import com.controltv.remote.scrcpy.ControlMessage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

private enum class Direction(val x: Int, val y: Int, val code: Int, val icon: Int, val align: Alignment) {
    UP(0, -1, KeyEvent.KEYCODE_DPAD_UP, R.drawable.ic_up, Alignment.TopCenter),
    DOWN(0, 1, KeyEvent.KEYCODE_DPAD_DOWN, R.drawable.ic_down, Alignment.BottomCenter),
    LEFT(-1, 0, KeyEvent.KEYCODE_DPAD_LEFT, R.drawable.ic_left, Alignment.CenterStart),
    RIGHT(1, 0, KeyEvent.KEYCODE_DPAD_RIGHT, R.drawable.ic_right, Alignment.CenterEnd);

    companion object {
        fun of(v: Offset) = if (abs(v.x) > abs(v.y)) { if (v.x > 0) RIGHT else LEFT } else { if (v.y > 0) DOWN else UP }
    }
}

private const val OK = KeyEvent.KEYCODE_DPAD_CENTER

/**
 * The heart of the remote. As a ring it leans toward the direction pressed, lit by the TV's own colours. For swiping
 * and for the mouse pointer it relaxes into a soft square that follows the finger.
 */
@Composable
fun DirectionPad(vm: TvViewModel, size: Dp, glow: () -> Color, modifier: Modifier = Modifier, onMove: () -> Unit) {
    val mode = vm.padMode
    val haptics = rememberHaptics()
    val loudness = rememberLoudness(vm)
    var pressed by remember { mutableStateOf<Int?>(null) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var lastFinger by remember { mutableStateOf(Offset.Zero) }
    val direction = Direction.entries.firstOrNull { it.code == pressed }

    val morph by animateFloatAsState(if (mode == PadMode.BUTTONS) 0f else 1f, spring(0.62f, 200f), label = "morph")
    val tiltX by animateFloatAsState((direction?.y ?: 0) * -12f, Bouncy, label = "tiltX")
    val tiltY by animateFloatAsState((direction?.x ?: 0) * 12f, Bouncy, label = "tiltY")
    val sink by animateFloatAsState(if (pressed != null) 0.972f else 1f, Bouncy, label = "sink")
    val light by animateFloatAsState(
        if (direction != null || finger != null) 1f else 0f, tween(if (direction != null) 60 else 420), label = "light",
    )
    var lastDirection by remember { mutableStateOf(Direction.UP) }
    if (direction != null) lastDirection = direction
    val shape = RoundedCornerShape(percent = (50 - 32 * morph.coerceIn(0f, 1f)).toInt())
    val follow: (Offset?) -> Unit = { finger = it; if (it != null) lastFinger = it }

    val gesture = when (mode) {
        PadMode.SWIPE -> Modifier.pointerInput(mode) { swipes(vm, haptics, follow, onMove) }
        PadMode.POINTER -> Modifier.pointerInput(mode) { mouse(vm, haptics, follow) }
        PadMode.BUTTONS -> Modifier.pointerInput(mode) {
            holdKeys(vm, { pressed = it; if (it == OK) haptics.firm() else if (it != null) { haptics.tick(); onMove() } }) { at ->
                val v = at - Offset(this.size.width / 2f, this.size.height / 2f)
                if (hypot(v.x, v.y) < this.size.width * 0.21f) OK else Direction.of(v).code
            }
        }
    }

    Box(
        modifier.size(size).drawBehind { loudness.draw(this, morph.coerceIn(0f, 1f)) }
            .graphicsLayer {
                rotationX = tiltX; rotationY = tiltY; scaleX = sink; scaleY = sink
                cameraDistance = 14 * density
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.17f), Color.White.copy(alpha = 0.055f))))
            .drawBehind {
                val at = if (mode != PadMode.BUTTONS) lastFinger
                else center + Offset(lastDirection.x * this.size.width * 0.5f, lastDirection.y * this.size.height * 0.5f)
                if (light > 0f) drawCircle(
                    Brush.radialGradient(listOf(glow().copy(alpha = 0.7f * light), Color.Transparent), at, this.size.width * 0.5f),
                    this.size.width * 0.5f, at,
                )
                // The dish around OK, a shade darker than the ring, like the hollow of a real key.
                val open = 1f - morph.coerceIn(0f, 1f)
                if (open > 0f) drawCircle(Tone.Room.copy(alpha = 0.34f * open), this.size.width * 0.235f)
            }
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.03f))), shape).keySurface(shape)
            .semantics(mergeDescendants = true) {
                contentDescription = when (mode) { PadMode.BUTTONS -> "Direction pad"; PadMode.SWIPE -> "Swipe pad"; PadMode.POINTER -> "Touchpad for the pointer" }
                onClick("Select") { vm.press(OK); true }
                customActions = Direction.entries.map { d ->
                    CustomAccessibilityAction(d.name.lowercase().replaceFirstChar(Char::uppercase)) { vm.press(d.code); true }
                }
            }
            .then(gesture),
        Alignment.Center,
    ) {
        Direction.entries.forEach { d ->
            Icon(
                painterResource(d.icon), null,
                Modifier.align(d.align).padding(16.dp).size(28.dp).graphicsLayer {
                    alpha = if (vm.padMode == PadMode.POINTER) (1f - morph).coerceIn(0f, 1f) else 1f - 0.72f * morph.coerceIn(0f, 1f)
                    val push = if (d == direction) 3.dp.toPx() else 0f
                    translationX = d.x * push; translationY = d.y * push
                },
                tint = Tone.Text,
            )
        }
        val okDepth = rememberKeyDepth(pressed == OK)
        Box(
            Modifier.size(size * 0.38f).graphicsLayer {
                alpha = 1f - morph.coerceIn(0f, 1f)
                scaleX = (1f - 0.09f * okDepth.value) * (1f - 0.4f * morph); scaleY = scaleX
            }.drawBehind {
                // It is a lamp: some of its light falls on the dish around it.
                drawCircle(Brush.radialGradient(listOf(Tone.Light.copy(alpha = 0.32f + 0.25f * okDepth.value), Color.Transparent), center, this.size.width * 0.78f), this.size.width * 0.78f)
            }.clip(CircleShape).background(Brush.radialGradient(listOf(Tone.LightHigh, Tone.Light), Offset(size.value * 0.4f, 0f), size.value * 1.3f)).keySurface(CircleShape, okDepth),
            Alignment.Center,
        ) {
            AnimatedContent(loudness.label, transitionSpec = { fadeIn(tween(120)) togetherWith fadeOut(tween(90)) }, label = "ok text") { volume ->
                if (volume == MUTED) Icon(painterResource(R.drawable.ic_mute), "Muted", tint = Tone.OnLight)
                else Text(volume ?: "OK", color = Tone.OnLight, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), maxLines = 1)
            }
        }
        if (morph > 0.05f) Column(Modifier.padding(18.dp).graphicsLayer { alpha = morph.coerceIn(0f, 1f) * (1f - light) }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            val pointing = mode == PadMode.POINTER
            Text(
                loudness.label?.let { if (it == MUTED) "Muted" else "Volume $it" } ?: if (pointing) "Slide to point" else "Swipe to move",
                color = Tone.Text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            )
            Text(if (pointing) "Tap to click\nTwo fingers to scroll" else "Tap to select\nHold for options", color = Tone.Muted, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}

/** Each stretch the finger travels is one step on the TV. A tap selects, and holding still is a long press. */
private suspend fun PointerInputScope.swipes(vm: TvViewModel, haptics: Haptics, follow: (Offset?) -> Unit, onMove: () -> Unit) = coroutineScope {
    val step = 42.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        follow(down.position)
        var anchor = down.position
        var moved = false
        var held = false
        val holder = launch {
            delay(480)
            held = true
            haptics.hold()
            vm.key(ControlMessage.ACTION_DOWN, OK)
        }
        var finished = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                follow(change.position)
                if (!change.pressed) { finished = true; break }
                val delta = change.position - anchor
                if (!held && hypot(delta.x, delta.y) > step) {
                    holder.cancel()
                    moved = true
                    anchor = change.position
                    vm.press(Direction.of(delta).code)
                    haptics.tick()
                    onMove()
                }
            }
        } finally {
            holder.cancel()
            follow(null)
            if (held) vm.key(ControlMessage.ACTION_UP, OK)
            else if (finished && !moved) { vm.press(OK); haptics.firm() }
        }
    }
}

/** A laptop's touchpad: slide to move, tap to click, hold and slide to drag, two fingers to scroll. */
private suspend fun PointerInputScope.mouse(vm: TvViewModel, haptics: Haptics, follow: (Offset?) -> Unit) = coroutineScope {
    val notch = 26.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        follow(down.position)
        var travelled = 0f
        var rest = Offset.Zero // what was too little to send yet
        var turned = 0f
        var dragging = false
        var scrolling = false
        var sent = 0L
        val holder = launch {
            delay(450)
            dragging = true
            haptics.hold()
            vm.pointer(0, 0, true)
        }
        try {
            while (true) {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
                val fingers = event.changes.filter { it.pressed }
                if (fingers.isEmpty()) break
                val by = fingers.fold(Offset.Zero) { sum, it -> sum + it.positionChangeIgnoreConsumed() } / fingers.size.toFloat()
                follow(fingers.first().position)
                travelled += by.getDistance()
                if (travelled > viewConfiguration.touchSlop) holder.cancel()
                if (fingers.size > 1 && !dragging) {
                    holder.cancel()
                    scrolling = true
                    turned += by.y
                    val notches = (turned / notch).toInt()
                    if (notches != 0) { turned -= notches * notch; vm.pointer(0, 0, false, notches); haptics.tick() }
                } else if (!scrolling) {
                    // Slow movements are exact, fast ones cross the whole screen.
                    val speed = by.getDistance() / density / (event.changes.first().let { it.uptimeMillis - it.previousUptimeMillis }).coerceAtLeast(1)
                    rest += by / density * (1.1f + 2.4f * speed.coerceAtMost(1.6f))
                    val now = event.changes.first().uptimeMillis
                    if (now - sent >= 14 && (abs(rest.x) >= 1 || abs(rest.y) >= 1)) {
                        val whole = Offset(rest.x.toInt().toFloat(), rest.y.toInt().toFloat())
                        rest -= whole
                        sent = now
                        vm.pointer(whole.x.toInt(), whole.y.toInt(), dragging)
                    }
                }
            }
        } finally {
            holder.cancel()
            follow(null)
            if (dragging) vm.pointer(0, 0, false)
            else if (!scrolling && travelled <= viewConfiguration.touchSlop) { vm.pointer(0, 0, true); vm.pointer(0, 0, false); haptics.firm() }
        }
    }
}

private const val MUTED = "muted"

/** The volume as a ring of light around the pad. It appears when the volume changes, from the phone or the TV's own remote. */
private class Loudness {
    val shown = Animatable(0f)
    val fill = Animatable(0f)
    var label by mutableStateOf<String?>(null)
    private val outline = Path()
    private val lit = Path()
    private val measure = PathMeasure()

    fun draw(scope: DrawScope, square: Float): Unit = with(scope) {
        if (shown.value <= 0.01f) return
        val gap = 7.dp.toPx() * shown.value
        val corner = (size.width / 2 + gap) * (1f - 0.68f * square)
        val left = -gap; val top = -gap; val right = size.width + gap; val bottom = size.height + gap
        // Starts at the middle of the top, so the ring fills like a clock.
        outline.reset()
        outline.moveTo(center.x, top)
        outline.lineTo(right - corner, top)
        outline.arcTo(Rect(right - 2 * corner, top, right, top + 2 * corner), -90f, 90f, false)
        outline.lineTo(right, bottom - corner)
        outline.arcTo(Rect(right - 2 * corner, bottom - 2 * corner, right, bottom), 0f, 90f, false)
        outline.lineTo(left + corner, bottom)
        outline.arcTo(Rect(left, bottom - 2 * corner, left + 2 * corner, bottom), 90f, 90f, false)
        outline.lineTo(left, top + corner)
        outline.arcTo(Rect(left, top, left + 2 * corner, top + 2 * corner), 180f, 90f, false)
        outline.close()
        measure.setPath(outline, false)
        lit.reset()
        measure.getSegment(0f, measure.length * fill.value.coerceIn(0f, 1f), lit, true)
        drawPath(outline, Color.White.copy(alpha = 0.16f * shown.value), style = Stroke(4.dp.toPx()))
        if (fill.value > 0.004f) {
            drawPath(lit, Tone.Light.copy(alpha = 0.22f * shown.value), style = Stroke(11.dp.toPx(), cap = StrokeCap.Round))
            drawPath(lit, Tone.Light.copy(alpha = shown.value), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun rememberLoudness(vm: TvViewModel): Loudness {
    val loudness = remember { Loudness() }
    val volume = vm.volume
    var last by remember { mutableStateOf(volume) }
    LaunchedEffect(volume) { if (volume != null) loudness.fill.animateTo(volume.fraction, spring(0.72f, 420f)) }
    LaunchedEffect(volume, vm.volumeTouched) {
        val changed = last != null && volume != null && last != volume
        val touched = SystemClock.uptimeMillis() - vm.volumeTouched < 1000
        last = volume
        if (volume == null || !(changed || touched)) { loudness.shown.animateTo(0f); loudness.label = null; return@LaunchedEffect }
        loudness.label = if (volume.muted) MUTED else "${volume.level}"
        loudness.shown.animateTo(1f, spring(0.7f, 700f))
        delay(1300)
        loudness.label = null
        loudness.shown.animateTo(0f, tween(420))
    }
    return loudness
}

/** A tall rocker with a third key in its middle. */
@Composable
fun Rocker(vm: TvViewModel, height: Dp, top: Triple<Int, String, Int>, middle: Triple<Int, String, Int>, bottom: Triple<Int, String, Int>, name: String? = null) {
    Column(Modifier.width(62.dp).height(height).clip(RoundedCornerShape(31.dp)).background(Tone.Glass).keySurface(RoundedCornerShape(31.dp))) {
        listOf(top, middle, bottom).forEach { key ->
            val (icon, label, code) = key
            KeyButton(
                vm, icon, label, code, Modifier.weight(1f).fillMaxWidth(), RoundedCornerShape(26.dp),
                tint = if (code == middle.third) Tone.Muted else Tone.Text,
                color = Color.Transparent, raised = false, text = name?.let { if (key === top) "$it +" else if (key === bottom) "$it −" else null },
            )
        }
    }
}

/** Turning a TV off from far away can make it unreachable, so power needs a deliberate hold. */
@Composable
fun PowerButton(vm: TvViewModel) {
    val haptics = rememberHaptics()
    val fill = remember { Animatable(0f) }
    fun toggle() {
        vm.togglePower()
        haptics.done()
    }
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(Tone.Glass).keySurface(CircleShape)
            .drawBehind {
                if (fill.value > 0f) {
                    drawCircle(Tone.Danger.copy(alpha = 0.22f), this.size.minDimension / 2 * fill.value)
                    drawArc(
                        Tone.Danger, -90f, 360f * fill.value, false,
                        style = Stroke(4.dp.toPx()),
                    )
                }
            }
            .semantics { role = Role.Button; contentDescription = "TV power"; onClick("Turn the TV on or off") { toggle(); true } }
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        var done = false
                        val hold = launch { fill.animateTo(1f, tween(750, easing = LinearEasing)); done = true; toggle() }
                        while (awaitPointerEvent().changes.any { it.pressed }) Unit
                        hold.cancel()
                        if (!done) vm.notice = "Hold to turn the TV on or off"
                        launch { fill.animateTo(0f, tween(220)) }
                    }
                }
            },
        Alignment.Center,
    ) { Icon(painterResource(R.drawable.ic_power), null, tint = Tone.Danger) }
}
