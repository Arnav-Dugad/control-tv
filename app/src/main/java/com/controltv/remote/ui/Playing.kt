package com.controltv.remote.ui

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.scrcpy.NowPlaying
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val CardShape = RoundedCornerShape(28.dp)

/** Where things are on the screen, for whatever grows out of them. */
class Places {
    var card: Rect? = null
    var art: Rect? = null
    /** 0 while now playing is a card, 1 while it fills the screen. */
    val page = Animatable(0f)
}

/** The film's own artwork, or else that of the app that plays it. */
@Composable
fun artOf(vm: TvViewModel, now: NowPlaying?): ImageBitmap? {
    val picture = vm.pictures[now?.packageName ?: vm.front]
    return remember(now?.art, picture) { (now?.art ?: picture?.bitmap)?.asImageBitmap() }
}

/** Counts on between the TV's reports. */
@Composable
private fun positionOf(now: NowPlaying): Long {
    var position by remember { mutableLongStateOf(now.positionAt(SystemClock.elapsedRealtime())) }
    LaunchedEffect(now) { while (true) { position = now.positionAt(SystemClock.elapsedRealtime()); if (!now.playing) break; delay(500) } }
    return position
}

/** What the TV is playing, lit by its own artwork, with the keys that matter while watching. A tap opens it in full. */
@Composable
fun NowPlayingCard(vm: TvViewModel, now: NowPlaying, places: Places, onOpen: () -> Unit) {
    val art = artOf(vm, now)
    DisposableEffect(Unit) { onDispose { places.card = null; places.art = null } }
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned { places.card = it.onScreen() }.graphicsLayer { alpha = if (places.page.value > 0f) 0f else 1f }
            .pressable("Open now playing", shape = CardShape, fill = Tone.Glass, onClick = onOpen),
    ) {
        Backdrop(art, Modifier.matchParentSize(), 0.4f)
        Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(art, Modifier.height(56.dp).widthIn(56.dp, 96.dp).aspectRatio(art.shapeOf(1f)).onGloballyPositioned { places.art = it.onScreen() })
                Titles(now, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                PlayKeys(vm, now, 44.dp, 52.dp)
            }
            if (now.duration > 0) SeekBar(vm, now, Modifier.padding(end = 4.dp))
        }
    }
}

/** For films whose picture may not be copied: the TV plays, and the phone becomes its programme. */
@Composable
fun Theatre(vm: TvViewModel, places: Places, onOpen: () -> Unit) {
    val now = vm.playing
    val art = artOf(vm, now)
    val app = now?.app?.ifEmpty { null } ?: vm.apps.firstOrNull { it.packageName == vm.front }?.name
    if (now != null) DisposableEffect(Unit) { onDispose { places.card = null; places.art = null } }
    Box(
        Modifier.fillMaxSize().background(Tone.Room)
            .then(if (now == null) Modifier else Modifier.onGloballyPositioned { places.card = it.onScreen() }.pressable("Open now playing", onClick = onOpen)),
    ) {
        Backdrop(art, Modifier.fillMaxSize(), 0.62f)
        Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp), Arrangement.SpaceBetween) {
            Row(Modifier.weight(1f, fill = false), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Art(art, Modifier.heightIn(max = 104.dp).widthIn(max = 150.dp).aspectRatio(art.shapeOf(16f / 9)).onGloballyPositioned { if (now != null) places.art = it.onScreen() })
                if (now != null) Titles(now, Modifier.weight(1f), MaterialTheme.typography.titleLarge, lines = 3)
                else Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    Text(app ?: "Playing on the TV", style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("The picture stays on the TV", color = Tone.Text.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (now != null && now.duration > 0) SeekBar(vm, now)
            Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) { PlayKeys(vm, now, 50.dp, 60.dp, Arrangement.spacedBy(22.dp)) }
        }
    }
}

/**
 * Now playing in full. It grows out of the card, its artwork on a path of its own, and follows the finger back down.
 */
@Composable
fun PlayingPage(vm: TvViewModel, places: Places, onSleep: () -> Unit) {
    val progress = places.page
    if (progress.value <= 0f && !progress.isRunning) return
    // While the page leaves, it keeps showing what it showed last.
    var last by remember { mutableStateOf(vm.playing) }
    vm.playing?.let { last = it }
    val now = last ?: return
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val art = artOf(vm, now)
    fun close() { scope.launch { progress.animateTo(0f, spring(0.9f, 320f)) } }
    BackHandler(onBack = ::close)
    LaunchedEffect(vm.playing == null) { if (vm.playing == null) { delay(1500); close() } }
    val from = remember { places.card to places.art }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.onScreen().topLeft }) {
        val whole = Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val card = from.first?.translate(-origin) ?: Rect(0f, whole.bottom, whole.right, whole.bottom)
        val wide = maxWidth > maxHeight
        var artAt by remember { mutableStateOf<Rect?>(null) }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = progress.value
                clip = true
                shape = Window(card.toward(whole, p.coerceIn(0f, 1f)), 28.dp.toPx() * (1f - p.coerceIn(0f, 1f)))
            }.drawBehind { drawRect(lerp(Tone.Raised, Tone.Room, progress.value.coerceIn(0f, 1f))) }.pointerInput(Unit) {
                // Pulling down shrinks it back into its card.
                detectVerticalDragGestures(
                    onDragEnd = { if (progress.value < 0.86f) { haptics.tick(); close() } else scope.launch { progress.animateTo(1f, spring(0.8f, 380f)) } },
                    onDragCancel = { scope.launch { progress.animateTo(1f) } },
                ) { change, by -> change.consume(); scope.launch { progress.snapTo((progress.value - by / size.height).coerceIn(0.05f, 1f)) } }
            },
        ) {
            Backdrop(art, Modifier.fillMaxSize(), 0.55f)
            // It starts as light as the card, and deepens on the way.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }.background(Brush.verticalGradient(listOf(Tone.Room.copy(alpha = 0.15f), Tone.Room.copy(alpha = 0.78f)))))
            val hole = Modifier.onGloballyPositioned { artAt = it.onScreen().translate(-origin) }
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().graphicsLayer { alpha = ((progress.value - 0.45f) / 0.45f).coerceIn(0f, 1f) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    RoundIcon(R.drawable.ic_down, "Close", onClick = ::close)
                    Text("Now playing", color = Tone.Text.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
                    RoundIcon(R.drawable.ic_timer, "Sleep timer", tint = if (vm.sleepTimer != null) Tone.Candle else Tone.Text, onClick = onSleep)
                }
                if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(32.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(0.9f).fillMaxHeight(), Alignment.Center) { Box(Modifier.aspectRatio(art.shapeOf(1f)).then(hole)) }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { PageControls(vm, now) }
                } else Column(Modifier.fillMaxSize().padding(horizontal = 26.dp).padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp), Alignment.Center) { Box(Modifier.aspectRatio(art.shapeOf(1f)).then(hole)) }
                    PageControls(vm, now)
                }
            }
            // The artwork travels by itself, from its place in the card to its place on the page.
            val start = from.second?.translate(-origin)
            artAt?.let { target ->
                val at = { (start ?: target).toward(target, progress.value) }
                Box(
                    Modifier.layout { measurable, c ->
                        val r = at()
                        val placed = measurable.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1)))
                        layout(c.maxWidth, c.maxHeight) { placed.place(r.left.roundToInt(), r.top.roundToInt()) }
                    },
                ) { Art(art, Modifier.fillMaxSize(), 14.dp + 12.dp * progress.value.coerceIn(0f, 1f), calm = !now.playing) }
            }
        }
    }
}

@Composable
private fun PageControls(vm: TvViewModel, now: NowPlaying) = Column(Modifier.fillMaxWidth().widthIn(max = 520.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Titles(now, Modifier.fillMaxWidth(), MaterialTheme.typography.headlineMedium, lines = 2)
    if (now.duration > 0) SeekBar(vm, now)
    PlayKeys(vm, now, 62.dp, 82.dp, Arrangement.spacedBy(20.dp))
    val volume = vm.volume
    Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        KeyButton(vm, R.drawable.ic_vol_down, "Volume down", KeyEvent.KEYCODE_VOLUME_DOWN, Modifier.size(64.dp, 52.dp), RoundedCornerShape(22.dp))
        KeyButton(
            vm, R.drawable.ic_mute, "Mute", KeyEvent.KEYCODE_VOLUME_MUTE, Modifier.size(84.dp, 52.dp), RoundedCornerShape(22.dp),
            tint = if (volume?.muted == true) Tone.Candle else Tone.Text, text = volume?.takeIf { !it.muted }?.let { "${it.level}" },
        )
        KeyButton(vm, R.drawable.ic_vol_up, "Volume up", KeyEvent.KEYCODE_VOLUME_UP, Modifier.size(64.dp, 52.dp), RoundedCornerShape(22.dp))
    }
}

/** An opening with round corners, anywhere in the layer it belongs to. */
private class Window(val at: Rect, val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(at, CornerRadius(corner)))
}

private fun ImageBitmap?.shapeOf(otherwise: Float) = this?.let { (it.width.toFloat() / it.height).coerceIn(0.67f, 1.78f) } ?: otherwise

/** The artwork's colours, out of focus. */
@Composable
private fun Backdrop(art: ImageBitmap?, modifier: Modifier, strength: Float) = Crossfade(art, modifier, tween(700), label = "wash") {
    if (it != null) Image(it, null, Modifier.fillMaxSize().blur(40.dp).graphicsLayer { alpha = strength }, contentScale = ContentScale.Crop)
}

@Composable
private fun Art(art: ImageBitmap?, modifier: Modifier, corner: Dp = 14.dp, calm: Boolean = false) {
    // Paused, it steps back a little.
    val rest by animateFloatAsState(if (calm) 0.93f else 1f, spring(0.6f, 260f), label = "rest")
    Crossfade(art, modifier.graphicsLayer { scaleX = rest; scaleY = rest }.clip(RoundedCornerShape(corner)).background(Tone.Raised), tween(450), label = "art") {
        if (it != null) Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(painterResource(R.drawable.ic_play), null, tint = Tone.Light) }
    }
}

@Composable
private fun Titles(now: NowPlaying, modifier: Modifier, style: TextStyle, lines: Int = 1) = Column(modifier, Arrangement.spacedBy(3.dp)) {
    AnimatedContent(now.title.ifEmpty { now.app }, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(120)) }, label = "title") {
        // Long titles scroll by, unless animations are switched off on this phone.
        val moves = remember { ValueAnimator.areAnimatorsEnabled() } && lines == 1
        Text(it, if (moves) Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 3000) else Modifier, style = style, maxLines = lines, overflow = if (moves) TextOverflow.Clip else TextOverflow.Ellipsis)
    }
    val from = listOf(now.by, now.app.takeIf { now.title.isNotEmpty() }.orEmpty()).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
    if (from.isNotEmpty()) Text(from, color = Tone.Text.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Back, play or pause, and forward. Without anything known to be playing, one key does both. */
@Composable
private fun PlayKeys(vm: TvViewModel, now: NowPlaying?, side: Dp, main: Dp, spacing: Arrangement.Horizontal = Arrangement.Start) = Row(horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) {
    if (now?.skips == true) MediaKey(vm, R.drawable.ic_previous, "Previous", KeyEvent.KEYCODE_MEDIA_PREVIOUS, side)
    else MediaKey(vm, R.drawable.ic_rewind, "Rewind", KeyEvent.KEYCODE_MEDIA_REWIND, side)
    val icon = if (now == null) R.drawable.ic_play_pause else if (now.playing) R.drawable.ic_pause else R.drawable.ic_play
    // A circle while it plays, a rounder square while it waits.
    val round by animateIntAsState(if (now?.playing == false) 34 else 50, spring(0.5f, 300f), label = "round")
    Box(
        Modifier.size(main).pressable(shape = RoundedCornerShape(percent = round.coerceIn(0, 50)), fill = Tone.Light) { vm.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
            .semantics { contentDescription = if (now == null) "Play or pause" else if (now.playing) "Pause" else "Play" },
        Alignment.Center,
    ) {
        AnimatedContent(
            icon, transitionSpec = { (fadeIn(tween(160)) + scaleIn(initialScale = 0.5f)) togetherWith (fadeOut(tween(90)) + scaleOut(targetScale = 0.5f)) }, label = "play",
        ) { Icon(painterResource(it), null, Modifier.size(main * 0.46f), tint = Tone.OnLight) }
    }
    if (now?.skips == true) MediaKey(vm, R.drawable.ic_next, "Next", KeyEvent.KEYCODE_MEDIA_NEXT, side)
    else MediaKey(vm, R.drawable.ic_forward, "Fast forward", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, side)
}

@Composable
private fun MediaKey(vm: TvViewModel, @DrawableRes icon: Int, label: String, code: Int, size: Dp) =
    KeyButton(vm, icon, label, code, Modifier.size(size), color = Color.Transparent, raised = false)

/**
 * How far along it is. Where the TV's app allows it, the bar can be grabbed anywhere: it swells under the finger, shows
 * the time it would jump to, and jumps on letting go.
 */
@Composable
private fun SeekBar(vm: TvViewModel, now: NowPlaying, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val live by rememberUpdatedState(now)
    val position = positionOf(now)
    var held by remember { mutableStateOf<Float?>(null) }
    val shown = held ?: (position.toFloat() / now.duration).coerceIn(0f, 1f)
    val swell by animateFloatAsState(if (held != null) 1f else 0f, spring(0.6f, 500f), label = "swell")
    val label = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    fun jump(to: Float) = vm.seek((to * live.duration).toLong())
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val strong = held != null
        Text(clock((shown * now.duration).toLong()), color = if (strong) Tone.Light else Tone.Text.copy(alpha = 0.78f), style = if (strong) label.copy(fontSize = MaterialTheme.typography.labelLarge.fontSize) else label)
        Box(
            Modifier.weight(1f).height(36.dp)
                .semantics {
                    contentDescription = "Position"
                    stateDescription = clock(position)
                    progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                    if (now.seeks) setProgress { jump(it.coerceIn(0f, 1f)); true }
                }
                .then(if (!now.seeks) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun at(x: Float) = (x / size.width).coerceIn(0f, 1f)
                        var minute = -1
                        fun move(x: Float) {
                            val to = at(x)
                            held = to
                            // A tick for every fiftieth of the way.
                            val step = (to * 50).toInt()
                            if (step != minute) { if (minute >= 0) haptics.tick(); minute = step }
                        }
                        // Up and down belongs to the list behind this, so only sideways grabs the bar.
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume(); haptics.press(); move(change.position.x) }
                        if (drag != null) {
                            val finished = horizontalDrag(drag.id) { it.consume(); move(it.position.x) }
                            held?.let { if (finished) { haptics.firm(); jump(it) } }
                            held = null
                        } else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) {
                            currentEvent.changes.forEach { it.consume() }
                            haptics.firm()
                            jump(at(down.position.x))
                        }
                    }
                })
                .drawBehind {
                    val y = size.height / 2
                    val thick = (4.dp + 8.dp * swell).toPx()
                    val end = thick / 2 + (size.width - thick) * shown
                    drawLine(Color.White.copy(alpha = 0.2f), Offset(thick / 2, y), Offset(size.width - thick / 2, y), thick, StrokeCap.Round)
                    drawLine(Tone.Light, Offset(thick / 2, y), Offset(end, y), thick, StrokeCap.Round)
                    if (now.seeks) drawCircle(Tone.LightHigh, (6.dp + 5.dp * swell).toPx(), Offset(end, y))
                },
        )
        Text(clock(now.duration), color = Tone.Text.copy(alpha = 0.78f), style = label)
    }
}

internal fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
