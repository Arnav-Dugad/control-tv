package com.controltv.remote.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.DrawableRes
import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.scrcpy.AppPicture
import com.controltv.remote.scrcpy.NowPlaying
import com.controltv.remote.scrcpy.TvApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.absoluteValue

private val CardShape = RoundedCornerShape(26.dp)

/** What the TV is playing, lit by its own artwork, with the keys that matter while watching. */
@Composable
fun NowPlayingCard(vm: TvViewModel, now: NowPlaying) {
    val picture = vm.pictures[now.packageName]
    val art = remember(now.art, picture) { (now.art ?: picture?.bitmap)?.asImageBitmap() }
    var position by remember { mutableLongStateOf(0L) }
    LaunchedEffect(now) { while (true) { position = now.positionAt(SystemClock.elapsedRealtime()); if (!now.playing) break; delay(500) } }
    Box(Modifier.fillMaxWidth().clip(CardShape).background(Tone.Surface).keySurface(CardShape)) {
        Crossfade(art, Modifier.matchParentSize(), tween(700), label = "wash") {
            if (it != null) Image(it, null, Modifier.fillMaxSize().blur(36.dp).graphicsLayer { alpha = 0.42f }, contentScale = ContentScale.Crop)
        }
        Column(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Crossfade(art, Modifier.height(56.dp).widthIn(56.dp, 88.dp).clip(RoundedCornerShape(14.dp)).background(Tone.Raised), tween(450), label = "art") {
                    if (it != null) Image(it, null, Modifier.fillMaxHeight().aspectRatio((it.width.toFloat() / it.height).coerceIn(1f, 1.57f)), contentScale = ContentScale.Crop)
                    else Box(Modifier.size(56.dp), Alignment.Center) { Icon(painterResource(R.drawable.ic_play), null, tint = Tone.Lamp) }
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    AnimatedContent(now.title.ifEmpty { now.app }, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(120)) }, label = "title") {
                        // Long titles scroll by, unless animations are switched off on this phone.
                        val moves = remember { ValueAnimator.areAnimatorsEnabled() }
                        Text(it, if (moves) Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 3000) else Modifier, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = if (moves) TextOverflow.Clip else TextOverflow.Ellipsis)
                    }
                    val from = listOf(now.by, now.app.takeIf { now.title.isNotEmpty() }.orEmpty()).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
                    if (from.isNotEmpty()) Text(from, color = Tone.Text.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (now.skips) MediaKey(vm, R.drawable.ic_previous, "Previous", KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    else MediaKey(vm, R.drawable.ic_rewind, "Rewind", KeyEvent.KEYCODE_MEDIA_REWIND)
                    Box(
                        Modifier.size(50.dp).pressable(shape = CircleShape, fill = Tone.Lamp) { vm.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                            .semantics { contentDescription = if (now.playing) "Pause" else "Play" },
                        Alignment.Center,
                    ) {
                        AnimatedContent(
                            now.playing, transitionSpec = { (fadeIn(tween(160)) + scaleIn(initialScale = 0.5f)) togetherWith (fadeOut(tween(90)) + scaleOut(targetScale = 0.5f)) }, label = "play",
                        ) { Icon(painterResource(if (it) R.drawable.ic_pause else R.drawable.ic_play), null, tint = Tone.OnLamp) }
                    }
                    if (now.skips) MediaKey(vm, R.drawable.ic_next, "Next", KeyEvent.KEYCODE_MEDIA_NEXT)
                    else MediaKey(vm, R.drawable.ic_forward, "Fast forward", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                }
            }
            if (now.duration > 0) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(position), color = Tone.Text.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))
                Box(Modifier.weight(1f).height(4.dp).drawBehind {
                    val y = size.height / 2
                    val inset = size.height / 2
                    val end = inset + (size.width - 2 * inset) * (position.toFloat() / now.duration).coerceIn(0f, 1f)
                    drawLine(Tone.Text.copy(alpha = 0.2f), Offset(inset, y), Offset(size.width - inset, y), size.height, StrokeCap.Round)
                    drawLine(Tone.Lamp, Offset(inset, y), Offset(end, y), size.height, StrokeCap.Round)
                })
                Text(clock(now.duration), color = Tone.Text.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))
            }
        }
    }
}

private fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun MediaKey(vm: TvViewModel, @DrawableRes icon: Int, label: String, code: Int) =
    KeyButton(vm, icon, label, code, Modifier.size(44.dp), color = Color.Transparent, raised = false)

private val BrandColors = mapOf(
    "youtube" to 0xFFE0322B, "netflix" to 0xFFC11119, "amazonvideo" to 0xFF1487C9, "hotstar" to 0xFF1C4FD6, "spotify" to 0xFF1C9C4B,
    "disney" to 0xFF1B3FA8, "sonyliv" to 0xFFC27A12, "jio" to 0xFFB3246B, "plex" to 0xFFB9831A, "apple" to 0xFF565A61,
)

private fun TvApp.color(): Color =
    BrandColors.entries.firstOrNull { it.key in packageName }?.let { Color(it.value) }
        ?: Color.hsl((packageName.hashCode() % 360).absoluteValue.toFloat(), 0.38f, 0.36f)

private val TileShape = RoundedCornerShape(18.dp)

/** An app as it looks on the TV's own home screen. Until its artwork has arrived, its name on a colour of its own. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppTile(app: TvApp, picture: AppPicture?, modifier: Modifier = Modifier, pinned: Boolean = false, onPin: (() -> Unit)? = null, onOpen: () -> Unit) {
    val haptics = rememberHaptics()
    val color = remember(app.packageName) { app.color() }
    val source = remember { MutableInteractionSource() }
    val depth = remember { KeyDepth() }
    LaunchedEffect(source) {
        source.interactions.collectLatest { if (it is PressInteraction.Press) depth.move(true) else if (it is PressInteraction.Release || it is PressInteraction.Cancel) depth.move(false) }
    }
    Box(
        modifier.aspectRatio(16f / 9).sinking(depth).combinedClickable(
            source, null,
            onLongClickLabel = if (onPin == null) null else if (pinned) "Unpin" else "Pin",
            onLongClick = onPin?.let { { haptics.hold(); it() } },
        ) { haptics.firm(); onOpen() }
            .semantics(mergeDescendants = true) { contentDescription = app.name }
            .clip(TileShape).background(Brush.linearGradient(listOf(color, lerp(color, Tone.Room, 0.45f)))).keySurface(TileShape, depth),
        Alignment.Center,
    ) {
        Crossfade(picture, Modifier.fillMaxSize(), tween(400), label = "tile") { p ->
            val image = remember(p) { p?.bitmap?.asImageBitmap() }
            when {
                image == null -> Box(Modifier.fillMaxSize().padding(8.dp), Alignment.Center) { Name(app.name) }
                p!!.wide -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Column(Modifier.fillMaxSize().padding(6.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Image(image, null, Modifier.weight(1f, fill = false).heightIn(max = 32.dp).aspectRatio(1f))
                    Name(app.name, lines = 1)
                }
            }
        }
        if (pinned) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(Tone.Room.copy(alpha = 0.75f)), Alignment.Center) {
            Icon(painterResource(R.drawable.ic_pin), "Pinned", Modifier.size(12.dp), tint = Tone.Lamp)
        }
    }
}

@Composable
private fun Name(name: String, lines: Int = 2) =
    Text(name, style = MaterialTheme.typography.labelMedium, color = Color.White, textAlign = TextAlign.Center, maxLines = lines, overflow = TextOverflow.Ellipsis)
