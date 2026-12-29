package com.controltv.remote.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.Tv
import com.controltv.remote.link.NearbyTv
import com.controltv.remote.link.NotAllowed
import com.controltv.remote.link.PhoneLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.SocketTimeoutException

private const val TAILSCALE = "com.tailscale.ipn"

private const val DOWNLOAD = "github.com/Arnav-Dugad/control-tv"

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SetupScreen(vm: TvViewModel, shared: SharedTransitionScope, screen: AnimatedVisibilityScope, canClose: Boolean, onClose: () -> Unit) {
    val pager = rememberPagerState(if (vm.scanned != null) 2 else 0) { 3 }
    val haptics = rememberHaptics()
    var joined by remember { mutableStateOf<Tv?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val charge = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var byAddress by remember { mutableStateOf(false) }
    fun go(page: Int) { scope.launch { pager.animateScrollToPage(page, animationSpec = spring(0.9f, 220f)) } }
    fun open(tv: Tv) { vm.save(tv); onClose(); vm.open(tv) }

    /** The connected moment: light runs up the cable, the TV comes on, and its screen grows into the live picture. */
    fun done(tv: Tv) {
        joined = tv
        scope.launch {
            val pulses = launch { for (i in 0..9) { haptics.rise(i / 9f); delay(150L - i * 10) } }
            charge.animateTo(1f, tween(1050, easing = FastOutSlowInEasing))
            pulses.cancel()
            haptics.done()
            charge.animateTo(1.35f, spring(0.4f, 300f))
            delay(200)
            vm.justJoined = true
            open(tv)
        }
    }
    LaunchedEffect(vm.scanned) { if (vm.scanned != null) pager.scrollToPage(2) }
    BackHandler(pager.currentPage > 0) { if (byAddress) byAddress = false else go(pager.currentPage - 1) }

    Column(
        Modifier.fillMaxSize().roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.35f + 0.25f * pager.currentPage).safeDrawingPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(3) { i ->
                    val width by animateDpAsState(if (i == pager.currentPage) 26.dp else 8.dp, spring(0.7f, 400f), label = "dot")
                    val color by animateColorAsState(if (i <= pager.currentPage) Tone.Light else Tone.Rim, label = "dot color")
                    Box(Modifier.size(width, 8.dp).clip(CircleShape).background(color))
                }
            }
            if (canClose && joined == null) RoundIcon(R.drawable.ic_close, "Close setup", onClick = onClose)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(0.7f, fill = false).heightIn(max = 280.dp).fillMaxHeight()) {
            Illustration({ (pager.currentPage + pager.currentPageOffsetFraction) * 1.5f }, { charge.value }, Modifier.fillMaxSize())
            joined?.let { tv ->
                val at = tvScreen(Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), 1f)
                with(LocalDensity.current) {
                    val frame = with(shared) { Modifier.sharedBounds(rememberSharedContentState("tv-${tv.id}"), screen, boundsTransform = { _, _ -> spring(0.82f, 110f) }) }
                    Box(
                        Modifier.offset(at.left.toDp(), at.top.toDp()).size(at.width.toDp(), at.height.toDp()).then(frame).clip(RoundedCornerShape(10.dp))
                            .graphicsLayer { alpha = (charge.value * 2f - 1f).coerceIn(0f, 1f) }.background(Tone.Light),
                    )
                }
            }
        }
        if (joined != null) Column(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 26.dp), Arrangement.spacedBy(14.dp)) {
            Entrance(0) { Text("Connected", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.displaySmall) }
            Entrance(2) { Text(joined!!.name, color = Tone.Light, style = MaterialTheme.typography.titleLarge) }
        }
        else HorizontalPager(pager, Modifier.weight(1f)) { page ->
            Column(Modifier.fillMaxSize().widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(horizontal = 26.dp), Arrangement.spacedBy(14.dp)) {
                when (page) {
                    0 -> {
                        Page("Your TV, wherever you are", "See its screen and control it from your phone, over a link only your own devices can use.")
                        Text(stringResource(R.string.made_by), color = Tone.Light, style = MaterialTheme.typography.labelLarge)
                    }
                    1 -> {
                        Page("Put Control TV on the TV", "It is the same app. On the TV it only waits for the phones you allow.")
                        Step(1, "On the TV, install “Downloader” from the Play Store.")
                        Step(2, "In it, go to $DOWNLOAD and install the latest release.")
                        Step(3, "Open Control TV on the TV.")
                    }
                    else -> if (byAddress) ByAddress(vm, ::open) else FindTv(vm, active = pager.currentPage == 2, onScan = { scanning = true }, onAddress = { byAddress = true }, onDone = ::done)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (pager.currentPage < 2) PrimaryButton(
            if (pager.currentPage == 0) "Set up" else "It's open on the TV",
            Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 26.dp, vertical = 16.dp),
        ) { go(pager.currentPage + 1) }
    }
    AnimatedVisibility(scanning, enter = fadeIn(tween(220)) + scaleIn(spring(0.85f, 350f), 0.94f), exit = fadeOut(tween(200))) {
        Scanner({ vm.scanned = it; vm.startPairing = true; scanning = false }) { scanning = false }
    }
}

/** Lists TVs that have Control TV open, then shows the number to compare with the one on the TV. */
@Composable
private fun FindTv(vm: TvViewModel, active: Boolean, onScan: () -> Unit, onAddress: () -> Unit, onDone: (Tv) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tvs by produceState(emptyList<NearbyTv>(), active) { if (active) PhoneLink.nearby(context).collect { value = it } }
    var choice by remember { mutableStateOf<NearbyTv?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    fun pair(tv: NearbyTv) {
        choice = tv
        code = null
        problem = null
        scope.launch {
            try {
                val name = PhoneLink.pair(context, tv) { code = it }
                val old = vm.tvs.firstOrNull { it.link == tv.id }
                onDone(old ?: Tv(name, Tv.LINK + tv.id))
            } catch (e: IOException) {
                Log.w("Setup", "Pairing with the TV failed", e)
                problem = when (e) {
                    is NotAllowed -> "The TV said no. Open Control TV on the TV, tap its name here, and choose Allow on the TV."
                    is SocketTimeoutException -> "The TV did not answer. Check that Control TV is open on it and that both are online."
                    else -> "That did not work. Try again."
                }
                choice = null
            }
        }
    }

    val scanned = vm.scanned
    LaunchedEffect(scanned) {
        // A code scanned here is asked for at once. One opened from outside the app waits for a tap.
        if (scanned != null && vm.startPairing) { vm.startPairing = false; pair(tvs.firstOrNull { it.id == scanned } ?: NearbyTv(scanned, "your TV", emptyList())) }
    }

    val chosen = choice
    if (chosen != null) {
        Page(if (code == null) "Asking ${chosen.name}…" else "Same number on the TV?", if (code == null) "This takes a few seconds." else "If it matches, choose Allow on the TV.")
        AnimatedVisibility(code != null) {
            Text(code.orEmpty(), color = Tone.Light, style = MaterialTheme.typography.displaySmall.copy(fontSize = 60.sp, lineHeight = 68.sp))
        }
        if (code == null) LinearProgressIndicator(Modifier.fillMaxWidth(), trackColor = Tone.Raised)
        return
    }
    Page("Find your TV", "Open Control TV on the TV. You only do this once.")
    problem?.let { Text(it, color = Tone.Danger, style = MaterialTheme.typography.bodyMedium) }
    if (scanned == null) PrimaryButton("Scan the code on the TV", Modifier.fillMaxWidth(), onClick = onScan)
    val shown = if (scanned != null && tvs.none { it.id == scanned }) listOf(NearbyTv(scanned, "The TV you scanned", emptyList())) + tvs else tvs
    shown.forEach { tv ->
        Row(
            Modifier.fillMaxWidth().pressable(shape = RoundedCornerShape(22.dp), fill = Tone.Surface) { pair(tv) }.padding(20.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_tv), null, tint = Tone.Light)
            Text(tv.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(painterResource(R.drawable.ic_right), null, tint = Tone.Muted)
        }
    }
    if (scanned != null) QuietButton("Scan another code", Modifier.fillMaxWidth(), onClick = onScan)
    if (shown.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), trackColor = Tone.Raised)
        Text("Also looking for it on this Wi-Fi…", color = Tone.Muted, style = MaterialTheme.typography.bodyMedium)
    }
    if (typing) {
        val id = PhoneLink.validId(typed.filterNot(Char::isWhitespace))
        Field(typed, { typed = it }, "TV ID", placeholder = "Shown under the code on the TV", keyboard = KeyboardOptions(autoCorrectEnabled = false))
        PrimaryButton("Connect", Modifier.fillMaxWidth(), id != null) { pair(NearbyTv(id!!, "your TV", emptyList())) }
    } else QuietButton("Type the TV's ID instead", Modifier.fillMaxWidth()) { typing = true }
    QuietButton("Use Tailscale or a home address", Modifier.fillMaxWidth(), onClick = onAddress)
}

/** For a TV without the TV app: reach its debugging service directly by address. */
@Composable
private fun ByAddress(vm: TvViewModel, onDone: (Tv) -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("BRAVIA") }
    var host by remember { mutableStateOf("") }
    val tunnelOn by produceState(vm.vpnActive()) { while (true) { delay(1500); value = vm.vpnActive() } }
    Page("Add by address", "Turn on USB debugging and Wireless debugging in the TV's Developer options. Away from home, both devices need Tailscale.")
    Status(tunnelOn, "Tailscale is on, on this phone", "Tailscale is off on this phone")
    QuietButton("Open Tailscale") { openTailscale(context) }
    Field(name, { name = it }, "Name")
    Field(host, { host = it }, "TV address", placeholder = "100.x.y.z", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
    PrimaryButton("Connect", Modifier.fillMaxWidth(), host.isNotBlank()) {
        val (address, port) = splitPort(host.trim())
        onDone(Tv(name.trim().ifEmpty { "TV" }, address, port))
    }
}

/** Accepts "address" or "address:port"; a bare IPv6 address has several colons and no port. */
internal fun splitPort(input: String): Pair<String, Int> {
    val port = input.substringAfterLast(':', "").toIntOrNull()
    return if (input.count { it == ':' } == 1 && port in 1..65535) input.substringBeforeLast(':') to port!! else input to 5555
}

private fun openTailscale(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(TAILSCALE)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$TAILSCALE"))
    runCatching { context.startActivity(intent) }
}

@Composable
private fun Page(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.displaySmall)
    Text(body, color = Tone.Muted, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Step(number: Int, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(32.dp).clip(CircleShape).background(Tone.Raised), Alignment.Center) { Text("$number", color = Tone.Light, style = MaterialTheme.typography.labelLarge) }
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Status(on: Boolean, yes: String, no: String) {
    val color by animateColorAsState(if (on) Tone.Good else Tone.Muted, label = "status")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(if (on) R.drawable.ic_check else R.drawable.ic_close), null, tint = color)
        Text(if (on) yes else no, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

/** Where the TV's screen sits in the picture above the steps. */
private fun tvScreen(size: Size, near: Float): Rect {
    val u = minOf(size.width / 390f, size.height / 260f)
    val at = Offset(size.width / 2 - 158 * u + 12 * u * near + 5 * u, size.height / 2 - 92 * u + 5 * u)
    return Rect(at, Size(186 * u, 102 * u))
}

/** One scene that develops with the steps: devices apart, a tunnel joins them, the TV lights up, light flows. */
@Composable
private fun Illustration(progressOf: () -> Float, chargeOf: () -> Float, modifier: Modifier) {
    val flow by rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "flow")
    val path = remember { Path() }
    val drawn = remember { Path() }
    val measure = remember { PathMeasure() }
    Canvas(modifier) {
        val progress = progressOf()
        val tunnel = progress.coerceIn(0f, 1f)
        val charge = chargeOf()
        val lit = (progress - 1f).coerceIn(0f, 1f) * (0.55f - 2f * charge).coerceAtLeast((charge * 2f - 1f).coerceIn(0.2f, 1f))
        val near = (progress / 3f).coerceIn(0f, 1f)
        val u = minOf(size.width / 390f, size.height / 260f)
        val mid = center
        val tv = Size(196 * u, 112 * u)
        val tvAt = Offset(mid.x - 158 * u + 12 * u * near, mid.y - 92 * u)
        val phone = Size(56 * u, 112 * u)
        val phoneAt = Offset(mid.x + 104 * u - 12 * u * near, mid.y - 6 * u)
        val glowAt = Offset(tvAt.x + tv.width / 2, tvAt.y + tv.height / 2)
        val glow = 0.10f + 0.45f * lit
        val reach = 210 * u * (1f + 0.5f * (charge - 0.6f).coerceAtLeast(0f))
        drawCircle(Brush.radialGradient(listOf(Tone.Light.copy(alpha = glow.coerceIn(0f, 1f)), Color.Transparent), glowAt, reach), reach, glowAt)

        val from = Offset(tvAt.x + tv.width / 2, tvAt.y + tv.height + 12 * u)
        val to = Offset(phoneAt.x, phoneAt.y + phone.height * 0.62f)
        path.reset(); path.moveTo(from.x, from.y)
        path.cubicTo(from.x, from.y + 74 * u, to.x - 60 * u, to.y + 10 * u, to.x, to.y)
        measure.setPath(path, false)
        drawPath(path, Tone.Rim, style = Stroke(7 * u, cap = StrokeCap.Round))
        drawn.reset(); measure.getSegment(0f, measure.length * tunnel, drawn, true)
        drawPath(drawn, Tone.Light, style = Stroke(7 * u, cap = StrokeCap.Round))
        if (charge > 0f) {
            // From the phone at the far end toward the TV, a bright head with a glow around it.
            val head = measure.length * (1f - (charge * 1.7f).coerceAtMost(1f))
            drawn.reset(); measure.getSegment(head, measure.length, drawn, true)
            drawPath(drawn, Tone.Light.copy(alpha = 0.28f), style = Stroke(20 * u, cap = StrokeCap.Round))
            drawPath(drawn, Tone.LightHigh, style = Stroke(7 * u, cap = StrokeCap.Round))
        }
        else if (tunnel > 0.99f) repeat(3) {
            drawCircle(Tone.OnLight, 2 * u, measure.getPosition(measure.length * ((flow + it / 3f) % 1f)))
        }

        drawRoundRect(Tone.Rim, tvAt, tv, CornerRadius(14 * u))
        drawRoundRect(lerp(Tone.Surface, Tone.Light, 0.85f * lit), tvAt + Offset(5 * u, 5 * u), Size(tv.width - 10 * u, tv.height - 10 * u), CornerRadius(10 * u))
        drawRoundRect(Tone.Rim, Offset(from.x - 26 * u, tvAt.y + tv.height + 6 * u), Size(52 * u, 6 * u), CornerRadius(3 * u))
        drawRoundRect(Tone.Text, phoneAt, phone, CornerRadius(13 * u))
        drawRoundRect(Tone.Room, phoneAt + Offset(4 * u, 4 * u), Size(phone.width - 8 * u, phone.height - 8 * u), CornerRadius(10 * u))
        val ring = Offset(phoneAt.x + phone.width / 2, phoneAt.y + phone.height * 0.62f)
        drawCircle(Tone.Raised, 17 * u, ring)
        drawCircle(lerp(Tone.Rim, Tone.Light, lit), 6.5f * u, ring)
        drawRoundRect(lerp(Tone.Raised, Tone.Light, 0.8f * lit), phoneAt + Offset(9 * u, 14 * u), Size(phone.width - 18 * u, 22 * u), CornerRadius(5 * u))
    }
}
