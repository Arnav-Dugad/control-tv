package com.controltv.remote.ui

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.GridKey
import com.controltv.remote.scrcpy.TvApp
import com.controltv.remote.scrcpy.TvCare

private val RowShape = RoundedCornerShape(22.dp)

/** Everything the remote can do, whether or not it has a place on the remote itself. */
@Composable
fun MoreSheet(vm: TvViewModel, onKey: (GridKey) -> Unit, onArrange: () -> Unit, onGuide: () -> Unit, onCheck: () -> Unit, onClose: () -> Unit) = Sheet("All controls", onClose) {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        KeyGrid(vm, GridKey.entries.filter { it != GridKey.MORE }, 68.dp, onKey)
        Spacer(Modifier.height(4.dp))
        Entry(R.drawable.ic_arrange, "Arrange your remote", "Move buttons, or hold it in one hand", onArrange)
        Entry(R.drawable.ic_swipe, "Gesture guide", "Swipe, pinch and slide, in one minute", onGuide)
        Entry(R.drawable.ic_check, "Check the connection", "Find out what is wrong, step by step", onCheck)
    }
}

@Composable
private fun Entry(@DrawableRes icon: Int, title: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressable(shape = RowShape, fill = Tone.Glass, onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, tint = Tone.Light)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
    }
    Icon(painterResource(R.drawable.ic_right), null, Modifier.size(20.dp), tint = Tone.Muted)
}

/** The TV's sockets by name. A TV that does not list them still gets the plain HDMI keys. */
@Composable
fun InputsSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("Inputs", onClose) {
    LaunchedEffect(Unit) { vm.loadInputs() }
    val inputs = vm.inputs
    if (inputs == null) LinearProgressIndicator(Modifier.fillMaxWidth(), trackColor = Tone.Raised)
    else Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        inputs.forEach { input ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).pressable("Switch to ${input.name}", shape = RowShape, fill = Tone.Glass) { vm.openInput(input); onClose() }.padding(horizontal = 18.dp, vertical = 12.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_input), null, tint = if (input.connected) Tone.Light else Tone.Muted)
                Text(input.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!input.connected) Text("Nothing plugged in", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        @Composable fun Socket(name: String, code: Int, modifier: Modifier) = QuietButton(name, modifier) { vm.press(code); onClose() }
        if (inputs.isEmpty()) {
            Text("This TV does not tell the names of its inputs, so these are the plain keys.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
            listOf(1 to KeyEvent.KEYCODE_TV_INPUT_HDMI_1, 3 to KeyEvent.KEYCODE_TV_INPUT_HDMI_3).forEach { (n, code) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Socket("HDMI $n", code, Modifier.weight(1f)); Socket("HDMI ${n + 1}", code + 1, Modifier.weight(1f)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Socket("Live TV", KeyEvent.KEYCODE_TV, Modifier.weight(1f))
            Socket("Input menu", KeyEvent.KEYCODE_TV_INPUT, Modifier.weight(1f))
        }
    }
}

/** What people otherwise walk to the TV for: a frozen app, a full memory, a restart. */
@Composable
fun CareSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("TV care", onClose) {
    LaunchedEffect(Unit) { vm.loadCare(); if (vm.apps.isEmpty()) vm.loadApps() }
    var chosen by remember { mutableStateOf<String?>(null) }
    var restarting by remember { mutableStateOf(false) }
    val care = vm.care
    val busy = vm.caring != null
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Gauge(care)
            Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                Column {
                    Text(if (care == null) "Checking…" else "${size(care.free)} free", style = MaterialTheme.typography.titleLarge)
                    if (care != null) Text("of ${size(care.total)}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                }
                QuietButton("Clear temporary files") { if (!busy) vm.clearCaches() }
            }
        }
        // The app's usual message would come up behind this sheet.
        val now = vm.caring ?: vm.notice
        var said by remember { mutableStateOf("") }
        if (now != null) said = now
        AnimatedVisibility(now != null) {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp)) {
                Text(said, color = if (busy) Tone.Candle else Tone.Light, style = MaterialTheme.typography.bodyMedium)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Tone.Candle, trackColor = Tone.Raised)
            }
        }
        vm.apps.firstOrNull { it.packageName == vm.front }?.let { app ->
            Text("On the TV now", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.width(92.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp))) { AppFace(app, vm.pictures[app.packageName]) }
                Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                QuietButton("Force close") { if (!busy) vm.closeApp(app) }
            }
        }
        QuietButton(if (restarting) "Tap again to restart the TV" else "Restart the TV", Modifier.fillMaxWidth(), if (restarting) Tone.Danger else Tone.Text) {
            if (restarting) { vm.restartTv(); onClose() } else restarting = true
        }
        AnimatedVisibility(restarting) {
            Text("It takes about two minutes. This phone reconnects by itself, as long as the TV is on Wi-Fi.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
        }
        Text("Apps", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium)
        val sizes = care?.sizes.orEmpty()
        // The ones that came with the TV cannot be removed, so they only matter when they take up space.
        val listed = vm.apps.sortedWith(compareByDescending<TvApp> { sizes[it.packageName] ?: 0 }.thenBy { it.name.lowercase() })
        if (listed.isEmpty()) Text(if (vm.loadingApps) "Asking the TV for its apps…" else "The TV did not list its apps. Close this and try again.", color = Tone.Muted, style = MaterialTheme.typography.bodyMedium)
        listed.forEach { app ->
            key(app.packageName) { AppRow(vm, app, sizes[app.packageName], chosen == app.packageName, busy) { chosen = if (chosen == app.packageName) null else app.packageName } }
        }
    }
}

@Composable
private fun AppRow(vm: TvViewModel, app: TvApp, bytes: Long?, open: Boolean, busy: Boolean, onToggle: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RowShape).background(if (open) Tone.Glass else Color.Transparent).animateContentSize(spring(0.85f, 420f)),
) {
    var sure by remember(open) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().pressable(if (open) "Close" else "Choose what to do", onClick = onToggle).padding(10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.width(76.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp))) { AppFace(app, vm.pictures[app.packageName]) }
        Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (bytes != null && bytes > 0) Text(size(bytes), color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
    }
    if (open) Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
        QuietButton("Force close", Modifier.weight(1f)) { if (!busy) { vm.closeApp(app); onToggle() } }
        if (!app.isSystem) QuietButton(if (sure) "Tap to confirm" else "Remove", Modifier.weight(1f), Tone.Danger) {
            if (!sure) sure = true else if (!busy) { vm.removeApp(app); onToggle() }
        }
    }
}

/** How full the TV is. It fills up as the answer arrives. */
@Composable
private fun Gauge(care: TvCare?) {
    val fill = remember { Animatable(0f) }
    val part = if (care == null || care.total <= 0) 0f else care.used.toFloat() / care.total
    LaunchedEffect(part) { fill.animateTo(part, spring(0.7f, 90f)) }
    Box(
        Modifier.size(104.dp).drawBehind {
            val w = 11.dp.toPx()
            val area = Size(size.width - w, size.height - w)
            val at = Offset(w / 2, w / 2)
            drawArc(Color.White.copy(alpha = 0.12f), 135f, 270f, false, at, area, style = Stroke(w, cap = StrokeCap.Round))
            if (fill.value > 0.003f) drawArc(if (part > 0.9f) Tone.Danger else Tone.Light, 135f, 270f * fill.value, false, at, area, style = Stroke(w, cap = StrokeCap.Round))
        },
        Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (care == null) "…" else "${(fill.value * 100).toInt()}%", style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
            Text("full", color = Tone.Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun size(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${(bytes / 1_000_000).coerceAtLeast(1)} MB"
