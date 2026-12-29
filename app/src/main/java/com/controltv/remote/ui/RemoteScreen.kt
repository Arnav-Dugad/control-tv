package com.controltv.remote.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.controltv.remote.Link
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.data.Tv
import kotlinx.coroutines.delay

private enum class Panel { TYPE, VOICE, APPS, TIMER, OPTIONS, PAIR, CHECK }

@Composable
fun RemoteScreen(vm: TvViewModel, tv: Tv, frame: Modifier, fullscreen: Boolean, setFullscreen: (Boolean) -> Unit) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    val ambient = remember { Ambient() }
    val live by animateFloatAsState(if (vm.hasPicture) 1f else 0.5f, spring(0.5f, 60f), label = "live") // the room brightens as the picture arrives
    val haptics = rememberHaptics()
    val listEnd = remember { ListEnd() }
    LaunchedEffect(vm.hasPicture) {
        while (vm.hasPicture) { delay(40); if (listEnd.reached(ambient, SystemClock.uptimeMillis())) haptics.thud() }
    }
    val busy = vm.link is Link.Busy
    LaunchedEffect(busy) { if (busy) { haptics.thud(); panel = panel.takeIf { it == Panel.CHECK } } }
    LaunchedEffect(vm.floating) { if (vm.floating) panel = null }
    val insets = WindowInsets.safeDrawing.asPaddingValues()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // On its way to or from the small screen, the window is tiny before or after Android says so.
        val floating = vm.floating || maxWidth < 280.dp || maxHeight < 280.dp
        val full = fullscreen || floating
        val wide = maxWidth > maxHeight
        val bar = 68.dp * (1 + (LocalDensity.current.fontScale - 1).coerceIn(0f, 1f) * 0.4f) // two lines of text, whatever their size
        val top = insets.calculateTopPadding() + bar
        val margin = 14.dp
        val direction = LocalLayoutDirection.current
        val start = insets.calculateStartPadding(direction)
        val end = insets.calculateEndPadding(direction)
        val usable = maxWidth - start - end
        val (vw, vh) = vm.videoSize
        val aspect = vw.toFloat() / vh
        val paneWidth = if (wide) usable * 0.56f else usable
        val stageWidth = if (full) maxWidth else paneWidth - margin * 2
        val stageHeight = when {
            full -> maxHeight
            !vm.mirror && !wide -> 132.dp
            else -> (stageWidth / aspect).coerceAtLeast(150.dp).coerceAtMost(if (wide) maxHeight - top - margin else maxHeight * 0.36f)
        }
        // The small screen is resized by Android itself, so there the picture has to follow at once.
        val motion: AnimationSpec<Dp> = if (floating) snap() else spring(0.85f, 380f)
        val x by animateDpAsState(if (full) 0.dp else start + margin, motion, label = "x")
        val y by animateDpAsState(if (full) 0.dp else top, motion, label = "y")
        val width by animateDpAsState(stageWidth, motion, label = "w")
        val height by animateDpAsState(stageHeight, motion, label = "h")
        val corner by animateDpAsState(if (full) 0.dp else 26.dp, motion, label = "corner")
        val density = LocalDensity.current

        if (!full) RoomGlow(ambient, { with(density) { Rect(x.toPx(), y.toPx(), (x + width).toPx(), (y + height).toPx()) } }, { live })

        if (!full) Controls(
            vm, { ambient.accent }, { if (vm.hasPicture) listEnd.moved(ambient, SystemClock.uptimeMillis()) },
            if (wide) Modifier.align(Alignment.TopEnd).padding(end = end).width(usable - paneWidth).fillMaxHeight().padding(top = insets.calculateTopPadding())
            else Modifier.fillMaxSize().padding(top = top + height),
            insets.calculateBottomPadding(), { panel = it }, { setFullscreen(true) },
            {
                val photo = ambient.view?.takeIf { vm.hasPicture }?.getBitmap(vw, vh)
                if (photo == null) vm.notice = "No picture to save yet" else { haptics.done(); vm.savePhoto(photo) }
            },
        )
        Stage(
            vm, ambient, vm.snapshots[tv.id],
            Modifier.offset(x, y).size(width, height).then(frame).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))), // springs overshoot
            onPair = { setFullscreen(false); panel = Panel.PAIR }, onCheck = { setFullscreen(false); panel = Panel.CHECK },
        )
        if (floating) Unit
        else if (!fullscreen) TopBar(vm, tv, Modifier.padding(start = start, top = insets.calculateTopPadding()).width(paneWidth).height(bar)) { panel = Panel.OPTIONS }
        else FullscreenKeys(vm, Modifier.align(Alignment.CenterEnd)) { setFullscreen(false) }
    }

    val close = { panel = null }
    when (panel) {
        Panel.TYPE -> TypeSheet(vm, close)
        Panel.VOICE -> VoiceSheet(vm, close)
        Panel.APPS -> AppsSheet(vm, close)
        Panel.TIMER -> TimerSheet(vm, close)
        Panel.OPTIONS -> OptionsSheet(vm, { panel = Panel.CHECK }, close)
        Panel.CHECK -> CheckSheet(vm, { panel = Panel.PAIR }, close)
        Panel.PAIR -> PairSheet(vm, tv, close)
        null -> Unit
    }
}

@Composable
private fun TopBar(vm: TvViewModel, tv: Tv, modifier: Modifier, onOptions: () -> Unit) = Row(
    modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    RoundIcon(R.drawable.ic_left, "Back to your TVs", onClick = vm::leave)
    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
        Text(tv.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        LinkStatus(vm)
    }
    RoundIcon(R.drawable.ic_tune, "Picture, sound and connection", onClick = onOptions)
    PowerButton(vm)
}

@Composable
private fun LinkStatus(vm: TvViewModel) {
    val link = vm.link
    val color by animateColorAsState(
        when (link) { is Link.On -> Tone.Good; is Link.Connecting, is Link.Busy -> Tone.Lamp; else -> Tone.Danger }, label = "status",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp), Alignment.Center) {
            // Only while something is happening: an endless animation would keep the phone drawing all evening.
            if (link is Link.Connecting) {
                val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
                    0f, 1f, infiniteRepeatable(tween(1600, easing = LinearOutSlowInEasing)), label = "pulse",
                )
                Box(Modifier.fillMaxSize().drawBehind { drawCircle(color.copy(alpha = 0.5f * (1 - pulse)), size.width / 2 * (1 + 1.4f * pulse)) })
            }
            Box(Modifier.fillMaxSize().drawBehind { drawCircle(color) })
        }
        Spacer(Modifier.width(8.dp))
        val label = when (link) {
            is Link.On -> (if (link.encrypted) { if (PhoneLink.relayed == true) "Private link, relayed" else "Private link" } else "Home network") + (vm.latencyMs?.let { "  $it ms" } ?: "")
            is Link.Connecting -> "Connecting"
            is Link.Busy -> "In use by ${link.by}"
            else -> "Not connected"
        }
        Text(label, color = Tone.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Controls(
    vm: TvViewModel, glow: () -> Color, onMove: () -> Unit, modifier: Modifier, bottom: Dp,
    onPanel: (Panel) -> Unit, onFullscreen: () -> Unit, onPhoto: () -> Unit,
) {
    val ready by animateFloatAsState(if (vm.link is Link.On) 1f else 0.42f, tween(500), label = "ready")
    BoxWithConstraints(modifier) {
        val pad = (maxWidth - 28.dp - 62.dp * 2 - 24.dp).coerceIn(170.dp, 226.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = bottom + 16.dp)
                .graphicsLayer { alpha = ready },
            Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            Entrance(0) {
                // Shares the width evenly, and scrolls sideways when large text needs more than that.
                BoxWithConstraints(Modifier.fillMaxWidth()) { val share = maxWidth / if (vm.mirror) 6 else 4; Row(Modifier.horizontalScroll(rememberScrollState())) {
                    @Composable fun Tool(@DrawableRes icon: Int, label: String, active: Boolean = false, onClick: () -> Unit) = Tool(icon, label, share, active, onClick)
                    Tool(R.drawable.ic_keyboard, "Type") { onPanel(Panel.TYPE) }
                    Tool(R.drawable.ic_apps, "Apps") { onPanel(Panel.APPS) }
                    Tool(R.drawable.ic_swipe, if (vm.swipePad) "Buttons" else "Swipe", vm.swipePad) { vm.changeSwipePad(!vm.swipePad) }
                    Tool(R.drawable.ic_timer, "Sleep", vm.sleepTimer != null) { onPanel(Panel.TIMER) }
                    if (vm.mirror) {
                        Tool(R.drawable.ic_camera, "Photo", onClick = onPhoto)
                        Tool(R.drawable.ic_fullscreen, "Expand", onClick = onFullscreen)
                    }
                } }
            }
            Entrance(1) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Rocker(
                        vm, pad, Triple(R.drawable.ic_vol_up, "Volume up", KeyEvent.KEYCODE_VOLUME_UP),
                        Triple(R.drawable.ic_mute, "Mute", KeyEvent.KEYCODE_VOLUME_MUTE),
                        Triple(R.drawable.ic_vol_down, "Volume down", KeyEvent.KEYCODE_VOLUME_DOWN),
                    )
                    DirectionPad(vm, pad, glow, onMove = onMove)
                    Rocker(
                        vm, pad, Triple(R.drawable.ic_up, "Channel up", KeyEvent.KEYCODE_CHANNEL_UP),
                        Triple(R.drawable.ic_input, "Change input", KeyEvent.KEYCODE_TV_INPUT),
                        Triple(R.drawable.ic_down, "Channel down", KeyEvent.KEYCODE_CHANNEL_DOWN), "CH",
                    )
                }
            }
            Entrance(2) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    KeyRow(vm, 60.dp, Modifier.weight(3f), Triple(R.drawable.ic_back, "Back", KeyEvent.KEYCODE_BACK),
                        Triple(R.drawable.ic_home, "Home", KeyEvent.KEYCODE_HOME), Triple(R.drawable.ic_menu, "TV menu", KeyEvent.KEYCODE_MENU))
                    Box(Modifier.weight(1f).height(60.dp).pressable(shape = RoundedCornerShape(22.dp), fill = Tone.Surface) { onPanel(Panel.VOICE) }, Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_mic), "Speak to type", tint = Tone.Lamp)
                    }
                }
            }
            Entrance(3) {
                AnimatedContent(
                    vm.playing != null, transitionSpec = { (fadeIn(tween(260, 60)) + scaleIn(spring(0.75f, 400f), 0.94f)) togetherWith fadeOut(tween(120)) }, label = "media",
                ) { showing ->
                    // While the card leaves, it keeps showing what it showed last.
                    var last by remember { mutableStateOf(vm.playing) }
                    vm.playing?.let { last = it }
                    val now = last
                    if (showing && now != null) NowPlayingCard(vm, now)
                    else KeyRow(vm, 52.dp, Modifier.fillMaxWidth(), Triple(R.drawable.ic_rewind, "Rewind", KeyEvent.KEYCODE_MEDIA_REWIND),
                        Triple(R.drawable.ic_play_pause, "Play or pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                        Triple(R.drawable.ic_forward, "Fast forward", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
                }
            }
            if (vm.shortcuts.isNotEmpty()) Entrance(4) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(vm.shortcuts, key = { it.packageName }) { app -> AppTile(app, vm.pictures[app.packageName], Modifier.width(124.dp).animateItem()) { vm.launchApp(app) } }
                }
            }
        }
    }
}

@Composable
private fun KeyRow(vm: TvViewModel, height: Dp, modifier: Modifier, vararg keys: Triple<Int, String, Int>) =
    Row(modifier, Arrangement.spacedBy(10.dp)) {
        keys.forEach { (icon, label, code) -> KeyButton(vm, icon, label, code, Modifier.weight(1f).height(height), RoundedCornerShape(22.dp)) }
    }

@Composable
private fun Tool(@DrawableRes icon: Int, label: String, width: Dp, active: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(if (active) Tone.Lamp else Tone.Text, label = "tool")
    Column(
        Modifier.widthIn(min = width).heightIn(min = 56.dp).pressable(onClick = onClick).padding(horizontal = 3.dp, vertical = 6.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(icon), null, tint = tint)
        AnimatedContent(label, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tool label") {
            Text(it, color = if (active) Tone.Lamp else Tone.Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/** In full screen, touches go to the TV; a small handle opens the few keys that touch cannot replace. */
@Composable
private fun FullscreenKeys(vm: TvViewModel, modifier: Modifier, onExit: () -> Unit) {
    var open by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    LaunchedEffect(open, touched) { if (open) { delay(5000); open = false } }
    Row(modifier.safeDrawingPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(open, transitionSpec = { (fadeIn() + slideInHorizontally { it / 2 }) togetherWith fadeOut() }, label = "keys") { isOpen ->
            if (isOpen) Column(Modifier.clip(RoundedCornerShape(30.dp)).background(Tone.Room.copy(alpha = 0.8f)).padding(6.dp), Arrangement.spacedBy(4.dp)) {
                RoundIcon(R.drawable.ic_close, "Exit full screen", onClick = onExit)
                RoundIcon(R.drawable.ic_back, "Back") { touched++; vm.press(KeyEvent.KEYCODE_BACK) }
                RoundIcon(R.drawable.ic_home, "Home") { touched++; vm.press(KeyEvent.KEYCODE_HOME) }
                RoundIcon(R.drawable.ic_play_pause, "Play or pause") { touched++; vm.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
            } else Box(Modifier.size(48.dp, 96.dp).clickable(onClickLabel = "Show keys", role = Role.Button) { open = true }, Alignment.CenterEnd) {
                Box(Modifier.size(5.dp, 52.dp).clip(CircleShape).background(Tone.Text.copy(alpha = 0.55f)))
            }
        }
    }
}
