package com.controltv.remote.ui

import android.os.SystemClock
import android.view.KeyEvent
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
import com.controltv.remote.data.GridKey
import com.controltv.remote.data.Hand
import com.controltv.remote.data.PadMode
import com.controltv.remote.data.Section
import com.controltv.remote.data.Tv
import com.controltv.remote.scrcpy.TvApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Panel { TYPE, VOICE, APPS, TIMER, OPTIONS, PAIR, CHECK, MORE, INPUTS, CARE }

@Composable
fun RemoteScreen(vm: TvViewModel, tv: Tv, frame: Modifier, fullscreen: Boolean, setFullscreen: (Boolean) -> Unit, onGuide: () -> Unit) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    var arranging by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<Opening?>(null) }
    var before by remember { mutableStateOf<IntArray?>(null) }
    val ambient = remember { Ambient() }
    val places = remember { Places() }
    val zoom = remember { Zoom() }
    val scope = rememberCoroutineScope()
    // The room brightens as the picture arrives, and goes dark with the TV.
    val live by animateFloatAsState(if (vm.awake == false) 0.12f else if (vm.hasPicture) 1f else 0.5f, spring(0.6f, 60f), label = "live")
    val haptics = rememberHaptics()
    val listEnd = remember { ListEnd() }

    // A black picture for a while means the app does not allow copying it. After the first time, that app needs no second wait.
    val private = remember { mutableStateSetOf<String>() }
    val source = vm.playing?.packageName ?: vm.front
    val black = ambient.blackFor * SAMPLE_MS > if (source in private) 500 else 3500
    val theatre = vm.mirror && vm.hasPicture && black && vm.awake != false
    LaunchedEffect(theatre, source) { if (theatre) source?.let(private::add) }
    val art = vm.playing?.art ?: vm.pictures[source]?.bitmap
    LaunchedEffect(theatre, art) { ambient.cover = art.takeIf { theatre } }

    LaunchedEffect(vm.hasPicture) {
        while (vm.hasPicture) { delay(40); if (listEnd.reached(ambient, SystemClock.uptimeMillis())) haptics.thud() }
    }
    val busy = vm.link is Link.Busy
    LaunchedEffect(busy) { if (busy) { haptics.thud(); panel = panel.takeIf { it == Panel.CHECK } } }
    LaunchedEffect(vm.floating) { if (vm.floating) { panel = null; arranging = false; places.page.snapTo(0f); zoom.reset() } }
    LaunchedEffect(vm.videoSize, fullscreen) { zoom.reset() }
    val insets = WindowInsets.safeDrawing.asPaddingValues()

    fun openPlaying() { scope.launch { places.page.animateTo(1f, spring(0.82f, 260f)) } }
    fun openApp(app: TvApp, from: Rect) {
        before = ambient.remember()
        opening = Opening(app, vm.pictures[app.packageName], from, vm.front == app.packageName)
        vm.launchApp(app)
    }
    fun photo() {
        val (w, h) = vm.videoSize
        val photo = ambient.view?.takeIf { vm.hasPicture }?.getBitmap(w, h)
        if (photo == null) vm.notice = "No picture to save yet" else { haptics.done(); vm.savePhoto(photo) }
    }
    fun use(key: GridKey) {
        panel = null
        when (key) {
            GridKey.VOICE -> panel = Panel.VOICE
            GridKey.TYPE -> panel = Panel.TYPE
            GridKey.APPS -> panel = Panel.APPS
            GridKey.TOUCH -> vm.changePadMode(PadMode.entries[(vm.padMode.ordinal + 1) % PadMode.entries.size])
            GridKey.EXPAND -> if (vm.mirror) setFullscreen(true) else vm.notice = "The picture is off. Turn it on in Picture and sound."
            GridKey.MORE -> panel = Panel.MORE
            GridKey.INPUTS -> panel = Panel.INPUTS
            GridKey.SLEEP -> panel = Panel.TIMER
            GridKey.PHOTO -> photo()
            GridKey.CARE -> panel = Panel.CARE
            GridKey.OPTIONS -> panel = Panel.OPTIONS
            else -> key.look(vm).code?.let(vm::press)
        }
    }

    val covered by remember { derivedStateOf { arranging || places.page.value > 0.5f } }
    BoxWithConstraints(Modifier.fillMaxSize().covered(covered)) {
        // On its way to or from the small screen, the window is tiny before or after Android says so.
        val floating = vm.floating || maxWidth < 280.dp || maxHeight < 280.dp
        val full = fullscreen || floating
        val wide = maxWidth > maxHeight
        val bar = 64.dp * (1 + (LocalDensity.current.fontScale - 1).coerceIn(0f, 1f) * 0.4f) // two lines of text, whatever their size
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
            else -> (stageWidth / aspect).coerceAtLeast(if (theatre) 232.dp else 150.dp).coerceAtMost(if (wide) maxHeight - top - margin else maxHeight * 0.36f)
        }
        // The small screen is resized by Android itself, so there the picture has to follow at once.
        val motion: AnimationSpec<Dp> = if (floating) snap() else spring(0.82f, 340f)
        val x by animateDpAsState(if (full) 0.dp else start + margin, motion, label = "x")
        val y by animateDpAsState(if (full) 0.dp else top, motion, label = "y")
        val width by animateDpAsState(stageWidth, motion, label = "w")
        val height by animateDpAsState(stageHeight, motion, label = "h")
        val corner by animateDpAsState(if (full) 0.dp else 28.dp, motion, label = "corner")
        val density = LocalDensity.current
        val stageAt = { with(density) { Rect(x.toPx(), y.toPx(), (x + width).toPx(), (y + height).toPx()) } }

        if (!full) RoomGlow(ambient, stageAt, { live })

        if (!full) Controls(
            vm, places, theatre, { ambient.accent }, { if (vm.hasPicture && !theatre) listEnd.moved(ambient, SystemClock.uptimeMillis()) },
            if (wide) Modifier.align(Alignment.TopEnd).padding(end = end).width(usable - paneWidth).fillMaxHeight().padding(top = insets.calculateTopPadding())
            else Modifier.fillMaxSize().padding(top = top + height),
            insets.calculateBottomPadding(), wide, ::use, ::openPlaying, ::openApp,
        )
        Stage(
            vm, ambient, zoom, vm.snapshots[tv.id], theatre, places,
            Modifier.offset(x, y).size(width, height).then(frame).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))), // springs overshoot
            onPair = { setFullscreen(false); panel = Panel.PAIR }, onCheck = { setFullscreen(false); panel = Panel.CHECK }, onOpenPlaying = ::openPlaying,
        )
        if (floating) Unit
        else if (!fullscreen) TopBar(vm, tv, Modifier.padding(start = start, top = insets.calculateTopPadding()).width(paneWidth).height(bar)) { panel = Panel.OPTIONS }
        else FullscreenKeys(vm, Modifier.align(Alignment.CenterEnd)) { setFullscreen(false) }
        if (!floating) opening?.let { o ->
            Flight(o, stageAt, vm.hasPicture, { before?.let(ambient::differs) == true }) { opening = null }
        }
    }
    if (!vm.floating) PlayingPage(vm, places) { panel = Panel.TIMER }
    AnimatedVisibility(arranging, enter = fadeIn(tween(200)) + slideInVertically(spring(0.85f, 320f)) { it / 5 }, exit = fadeOut(tween(180)) + slideOutVertically(tween(220)) { it / 6 }) {
        ArrangeScreen(vm) { arranging = false }
    }

    val close = { panel = null }
    when (panel) {
        Panel.TYPE -> TypeSheet(vm, close)
        Panel.VOICE -> VoiceSheet(vm, close)
        Panel.APPS -> AppsSheet(vm, ::openApp, close)
        Panel.TIMER -> TimerSheet(vm, close)
        Panel.OPTIONS -> OptionsSheet(vm, { panel = Panel.CHECK }, close)
        Panel.CHECK -> CheckSheet(vm, { panel = Panel.PAIR }, close)
        Panel.PAIR -> PairSheet(vm, tv, close)
        Panel.MORE -> MoreSheet(vm, ::use, { panel = null; arranging = true }, { panel = null; onGuide() }, { panel = Panel.CHECK }, close)
        Panel.INPUTS -> InputsSheet(vm, close)
        Panel.CARE -> CareSheet(vm, close)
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
        when (link) { is Link.On -> Tone.Light; is Link.Connecting, is Link.Busy -> Tone.Candle; else -> Tone.Danger }, label = "status",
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
    vm: TvViewModel, places: Places, theatre: Boolean, glow: () -> Color, onMove: () -> Unit, modifier: Modifier, bottom: Dp, wide: Boolean,
    onKey: (GridKey) -> Unit, onOpenPlaying: () -> Unit, onOpenApp: (TvApp, Rect) -> Unit,
) {
    val ready by animateFloatAsState(if (vm.link is Link.On) 1f else 0.42f, tween(500), label = "ready")
    val hand = if (wide) Hand.BOTH else vm.layout.hand
    BoxWithConstraints(modifier) {
        val whole = maxWidth
        val width by animateDpAsState(if (hand == Hand.BOTH) whole else whole * 0.82f, spring(0.8f, 320f), label = "hand width")
        val left by animateDpAsState(if (hand == Hand.RIGHT) whole * 0.18f else 0.dp, spring(0.8f, 320f), label = "hand side")
        val tall = maxHeight
        Column(
            Modifier.offset(x = left).width(width).fillMaxHeight().verticalScroll(rememberScrollState()).heightIn(min = if (hand == Hand.BOTH) 0.dp else tall)
                .padding(horizontal = 14.dp).padding(top = 14.dp, bottom = bottom + 16.dp).graphicsLayer { alpha = ready },
            // One-handed, everything rests at the bottom, where the thumb is.
            Arrangement.spacedBy(14.dp, if (hand == Hand.BOTH) Alignment.Top else Alignment.Bottom), Alignment.CenterHorizontally,
        ) {
            vm.layout.visible.forEachIndexed { i, section ->
                key(section) {
                    when (section) {
                        Section.PAD -> Entrance(i) { PadRow(vm, width, hand, glow, onMove) }
                        Section.KEYS -> Entrance(i) { KeyGrid(vm, vm.layout.keys, onKey = onKey) }
                        // In a film the picture's own place is the card.
                        Section.PLAYING -> if (!theatre || vm.playing == null) Entrance(i) {
                            AnimatedContent(
                                vm.playing != null, transitionSpec = { (fadeIn(tween(260, 60)) + scaleIn(spring(0.75f, 400f), 0.94f)) togetherWith fadeOut(tween(120)) }, label = "media",
                            ) { showing ->
                                // While the card leaves, it keeps showing what it showed last.
                                var last by remember { mutableStateOf(vm.playing) }
                                vm.playing?.let { last = it }
                                val now = last
                                if (showing && now != null) NowPlayingCard(vm, now, places, onOpenPlaying)
                                else KeyRow(vm, 54.dp, Modifier.fillMaxWidth(), Triple(R.drawable.ic_rewind, "Rewind", KeyEvent.KEYCODE_MEDIA_REWIND),
                                    Triple(R.drawable.ic_play_pause, "Play or pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                                    Triple(R.drawable.ic_forward, "Fast forward", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
                            }
                        }
                        Section.APPS -> if (vm.shortcuts.isNotEmpty()) Entrance(i) {
                            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(vm.shortcuts, key = { it.packageName }) { app -> AppTile(app, vm.pictures[app.packageName], Modifier.width(126.dp).animateItem()) { onOpenApp(app, it) } }
                            }
                        }
                    }
                }
            }
        }
        // The free strip beside a one-handed remote leads back to the full one.
        if (hand != Hand.BOTH) Box(Modifier.align(if (hand == Hand.LEFT) Alignment.CenterEnd else Alignment.CenterStart).width(whole * 0.18f), Alignment.Center) {
            RoundIcon(if (hand == Hand.LEFT) R.drawable.ic_right else R.drawable.ic_left, "Use the full width") { vm.changeLayout(vm.layout.copy(hand = Hand.BOTH)) }
        }
    }
}

/** The pad between volume and channels. One-handed, only the volume stays, on the thumb's side. */
@Composable
private fun PadRow(vm: TvViewModel, width: Dp, hand: Hand, glow: () -> Color, onMove: () -> Unit) {
    val both = hand == Hand.BOTH
    val pad = (width - 28.dp - 62.dp * (if (both) 2 else 1) - (if (both) 24.dp else 16.dp)).coerceIn(150.dp, 226.dp)
    val volume = @Composable {
        Rocker(
            vm, pad, Triple(R.drawable.ic_vol_up, "Volume up", KeyEvent.KEYCODE_VOLUME_UP),
            Triple(R.drawable.ic_mute, "Mute", KeyEvent.KEYCODE_VOLUME_MUTE),
            Triple(R.drawable.ic_vol_down, "Volume down", KeyEvent.KEYCODE_VOLUME_DOWN),
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        if (hand != Hand.RIGHT) volume()
        DirectionPad(vm, pad, glow, onMove = onMove)
        if (hand == Hand.RIGHT) volume()
        if (both) Rocker(
            vm, pad, Triple(R.drawable.ic_up, "Channel up", KeyEvent.KEYCODE_CHANNEL_UP),
            Triple(R.drawable.ic_input, "Change input", KeyEvent.KEYCODE_TV_INPUT),
            Triple(R.drawable.ic_down, "Channel down", KeyEvent.KEYCODE_CHANNEL_DOWN), "CH",
        )
    }
}

@Composable
private fun KeyRow(vm: TvViewModel, height: Dp, modifier: Modifier, vararg keys: Triple<Int, String, Int>) =
    Row(modifier, Arrangement.spacedBy(10.dp)) {
        keys.forEach { (icon, label, code) -> KeyButton(vm, icon, label, code, Modifier.weight(1f).height(height), RoundedCornerShape(22.dp)) }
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
