package com.controltv.remote.ui

import android.view.HapticFeedbackConstants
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.controltv.remote.Link
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.data.Tv
import com.controltv.remote.scrcpy.TvApp
import kotlinx.coroutines.delay
import kotlin.math.absoluteValue

private enum class Panel { TYPE, APPS, TIMER, OPTIONS, PAIR }

@Composable
fun RemoteScreen(vm: TvViewModel, tv: Tv, frame: Modifier, fullscreen: Boolean, setFullscreen: (Boolean) -> Unit) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    val ambient = remember { Ambient() }
    val left by animateColorAsState(ambient.left, tween(700), label = "left light")
    val right by animateColorAsState(ambient.right, tween(700), label = "right light")
    val live by animateFloatAsState(if (vm.hasPicture) 1f else 0.45f, tween(900), label = "live")
    val insets = WindowInsets.safeDrawing.asPaddingValues()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        val top = insets.calculateTopPadding() + 68.dp
        val margin = 14.dp
        val direction = LocalLayoutDirection.current
        val start = insets.calculateStartPadding(direction)
        val end = insets.calculateEndPadding(direction)
        val usable = maxWidth - start - end
        val (vw, vh) = vm.videoSize
        val aspect = vw.toFloat() / vh
        val paneWidth = if (wide) usable * 0.56f else usable
        val stageWidth = if (fullscreen) maxWidth else paneWidth - margin * 2
        val stageHeight = when {
            fullscreen -> maxHeight
            !vm.mirror && !wide -> 132.dp
            else -> (stageWidth / aspect).coerceIn(150.dp, if (wide) maxHeight - top - margin else maxHeight * 0.36f)
        }
        val motion = spring<Dp>(0.85f, 380f)
        val x by animateDpAsState(if (fullscreen) 0.dp else start + margin, motion, label = "x")
        val y by animateDpAsState(if (fullscreen) 0.dp else top, motion, label = "y")
        val width by animateDpAsState(stageWidth, motion, label = "w")
        val height by animateDpAsState(stageHeight, motion, label = "h")
        val corner by animateDpAsState(if (fullscreen) 0.dp else 26.dp, motion, label = "corner")
        val lightY = with(LocalDensity.current) { (y + height / 2).toPx() }

        Box(Modifier.fillMaxSize().roomLight(left, right, lightY, live))

        if (!fullscreen) Controls(
            vm, lerp(left, right, 0.5f),
            if (wide) Modifier.align(Alignment.TopEnd).padding(end = end).width(usable - paneWidth).fillMaxHeight().padding(top = insets.calculateTopPadding())
            else Modifier.fillMaxSize().padding(top = top + height),
            insets.calculateBottomPadding(), { panel = it }, { setFullscreen(true) },
            { ambient.view?.takeIf { vm.hasPicture }?.getBitmap(vw, vh)?.let(vm::savePhoto) ?: run { vm.notice = "No picture to save yet" } },
        )
        Stage(
            vm, ambient, vm.snapshots[tv.id],
            Modifier.offset(x, y).size(width, height).then(frame).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))), // springs overshoot
        ) { setFullscreen(false); panel = Panel.PAIR }
        if (!fullscreen) TopBar(vm, tv, Modifier.padding(start = start, top = insets.calculateTopPadding()).width(paneWidth)) { panel = Panel.OPTIONS }
        else FullscreenKeys(vm, Modifier.align(Alignment.CenterEnd)) { setFullscreen(false) }
    }

    val close = { panel = null }
    when (panel) {
        Panel.TYPE -> TypeSheet(vm, close)
        Panel.APPS -> AppsSheet(vm, close)
        Panel.TIMER -> TimerSheet(vm, close)
        Panel.OPTIONS -> OptionsSheet(vm, close)
        Panel.PAIR -> PairSheet(vm, tv, close)
        null -> Unit
    }
}

@Composable
private fun TopBar(vm: TvViewModel, tv: Tv, modifier: Modifier, onOptions: () -> Unit) = Row(
    modifier.height(68.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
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
        when (link) { is Link.On -> Tone.Good; is Link.Connecting -> Tone.Lamp; else -> Tone.Danger }, label = "status",
    )
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = LinearOutSlowInEasing)), label = "pulse",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).drawBehind {
            if (link !is Link.Failed) drawCircle(color.copy(alpha = 0.5f * (1 - pulse)), size.width / 2 * (1 + 1.4f * pulse))
            drawCircle(color)
        })
        Spacer(Modifier.width(8.dp))
        val label = when (link) {
            is Link.On -> (if (link.encrypted) { if (PhoneLink.relayed == true) "Private link, relayed" else "Private link" } else "Home network") + (vm.latencyMs?.let { "  $it ms" } ?: "")
            is Link.Connecting -> "Connecting"
            else -> "Not connected"
        }
        Text(label, color = Tone.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun Controls(
    vm: TvViewModel, glow: Color, modifier: Modifier, bottom: Dp,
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
                Row(Modifier.fillMaxWidth()) {
                    Tool(R.drawable.ic_keyboard, "Type") { onPanel(Panel.TYPE) }
                    Tool(R.drawable.ic_apps, "Apps") { onPanel(Panel.APPS) }
                    Tool(R.drawable.ic_swipe, if (vm.swipePad) "Buttons" else "Swipe", vm.swipePad) { vm.changeSwipePad(!vm.swipePad) }
                    Tool(R.drawable.ic_timer, "Sleep", vm.sleepTimer != null) { onPanel(Panel.TIMER) }
                    if (vm.mirror) {
                        Tool(R.drawable.ic_camera, "Photo", onClick = onPhoto)
                        Tool(R.drawable.ic_fullscreen, "Expand", onClick = onFullscreen)
                    }
                }
            }
            Entrance(1) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Rocker(
                        vm, pad, Triple(R.drawable.ic_vol_up, "Volume up", KeyEvent.KEYCODE_VOLUME_UP),
                        Triple(R.drawable.ic_mute, "Mute", KeyEvent.KEYCODE_VOLUME_MUTE),
                        Triple(R.drawable.ic_vol_down, "Volume down", KeyEvent.KEYCODE_VOLUME_DOWN),
                    )
                    DirectionPad(vm, pad, glow)
                    Rocker(
                        vm, pad, Triple(R.drawable.ic_up, "Channel up", KeyEvent.KEYCODE_CHANNEL_UP),
                        Triple(R.drawable.ic_input, "Change input", KeyEvent.KEYCODE_TV_INPUT),
                        Triple(R.drawable.ic_down, "Channel down", KeyEvent.KEYCODE_CHANNEL_DOWN), "CH",
                    )
                }
            }
            Entrance(2) {
                KeyRow(vm, 60.dp, Triple(R.drawable.ic_back, "Back", KeyEvent.KEYCODE_BACK),
                    Triple(R.drawable.ic_home, "Home", KeyEvent.KEYCODE_HOME), Triple(R.drawable.ic_menu, "TV menu", KeyEvent.KEYCODE_MENU))
            }
            Entrance(3) {
                KeyRow(vm, 52.dp, Triple(R.drawable.ic_rewind, "Rewind", KeyEvent.KEYCODE_MEDIA_REWIND),
                    Triple(R.drawable.ic_play_pause, "Play or pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                    Triple(R.drawable.ic_forward, "Fast forward", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
            }
            if (vm.shortcuts.isNotEmpty()) Entrance(4) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(vm.shortcuts, key = { it.packageName }) { app -> AppTile(app, Modifier.width(116.dp).animateItem()) { vm.launchApp(app) } }
                }
            }
        }
    }
}

@Composable
private fun KeyRow(vm: TvViewModel, height: Dp, vararg keys: Triple<Int, String, Int>) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        keys.forEach { (icon, label, code) -> KeyButton(vm, icon, label, code, Modifier.weight(1f).height(height), RoundedCornerShape(22.dp)) }
    }

@Composable
private fun RowScope.Tool(@DrawableRes icon: Int, label: String, active: Boolean = false, onClick: () -> Unit) {
    val tint by animateColorAsState(if (active) Tone.Lamp else Tone.Text, label = "tool")
    Column(
        Modifier.weight(1f).heightIn(min = 56.dp).pressable(onClick = onClick).padding(vertical = 6.dp),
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

private val BrandColors = mapOf(
    "youtube" to 0xFFE0322B, "netflix" to 0xFFC11119, "amazonvideo" to 0xFF1487C9, "hotstar" to 0xFF1C4FD6, "spotify" to 0xFF1C9C4B,
    "disney" to 0xFF1B3FA8, "sonyliv" to 0xFFC27A12, "jio" to 0xFFB3246B, "plex" to 0xFFB9831A, "apple" to 0xFF565A61,
)

private fun TvApp.color(): Color =
    BrandColors.entries.firstOrNull { it.key in packageName }?.let { Color(it.value) }
        ?: Color.hsl((packageName.hashCode() % 360).absoluteValue.toFloat(), 0.38f, 0.36f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppTile(app: TvApp, modifier: Modifier = Modifier, pinned: Boolean = false, onPin: (() -> Unit)? = null, onOpen: () -> Unit) {
    val view = LocalView.current
    val color = remember(app.packageName) { app.color() }
    Box(
        modifier.height(66.dp).clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(color, lerp(color, Tone.Room, 0.45f))))
            .combinedClickable(
                onLongClickLabel = if (onPin == null) null else if (pinned) "Unpin" else "Pin",
                onLongClick = onPin?.let { { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); it() } },
            ) { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onOpen() }
            .padding(10.dp),
        Alignment.Center,
    ) {
        Text(app.name, style = MaterialTheme.typography.labelMedium, color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (pinned) Icon(painterResource(R.drawable.ic_pin), "Pinned", Modifier.align(Alignment.TopEnd).size(14.dp), tint = Color.White)
    }
}
