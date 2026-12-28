package com.controltv.remote.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.Tv
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAILSCALE = "com.tailscale.ipn"

@Composable
fun SetupScreen(vm: TvViewModel, canClose: Boolean, onClose: () -> Unit) {
    val pager = rememberPagerState { 4 }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var name by remember { mutableStateOf("BRAVIA") }
    var host by remember { mutableStateOf("") }
    val tunnelOn by produceState(vm.vpnActive()) { while (true) { delay(1500); value = vm.vpnActive() } }
    fun go(page: Int) { scope.launch { pager.animateScrollToPage(page, animationSpec = spring(0.9f, 220f)) } }
    BackHandler(pager.currentPage > 0) { go(pager.currentPage - 1) }

    Column(
        Modifier.fillMaxSize().roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.35f + 0.2f * pager.currentPage).safeDrawingPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(4) { i ->
                    val width by animateDpAsState(if (i == pager.currentPage) 26.dp else 8.dp, spring(0.7f, 400f), label = "dot")
                    val color by animateColorAsState(if (i <= pager.currentPage) Tone.Lamp else Tone.Rim, label = "dot color")
                    Box(Modifier.size(width, 8.dp).clip(CircleShape).background(color))
                }
            }
            if (canClose) RoundIcon(R.drawable.ic_close, "Close setup", onClick = onClose)
        }
        Illustration({ pager.currentPage + pager.currentPageOffsetFraction }, Modifier.fillMaxWidth().weight(0.8f, fill = false).heightIn(max = 300.dp).fillMaxHeight())
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            Column(Modifier.fillMaxSize().widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(horizontal = 26.dp), Arrangement.spacedBy(14.dp)) {
                when (page) {
                    0 -> Page("Your TV, wherever you are", "See its screen and control it from your phone, over a link only your own devices can use.")
                    1 -> {
                        Page("Link your phone and TV", "Tailscale makes a private, encrypted path between them. Install it on both and sign in with the same account.")
                        Status(tunnelOn, "Tailscale is on, on this phone", "Tailscale is off on this phone")
                        QuietButton("Open Tailscale") { openTailscale(context) }
                    }
                    2 -> {
                        Page("Let your phone in", "Do this once on the TV:")
                        Step(1, "Open Settings › System › About.")
                        Step(2, "Press OK on “Android TV OS build” 7 times.")
                        Step(3, "In System › Developer options, turn on USB debugging and Wireless debugging.")
                    }
                    else -> {
                        Page("Add your TV", "Open Tailscale on the TV to see its address. It starts with 100. Stay near the TV for this first connection.")
                        Field(name, { name = it }, "Name")
                        Field(host, { host = it }, "TV address", placeholder = "100.x.y.z", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        val last = pager.currentPage == 3
        PrimaryButton(
            if (last) "Connect" else if (pager.currentPage == 0) "Set up" else "Next",
            Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 26.dp, vertical = 16.dp), !last || host.isNotBlank(),
        ) {
            if (!last) go(pager.currentPage + 1)
            else {
                val (address, port) = splitPort(host.trim())
                val tv = Tv(name.trim().ifEmpty { "TV" }, address, port)
                vm.save(tv)
                onClose()
                vm.open(tv)
            }
        }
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
    Box(Modifier.size(32.dp).clip(CircleShape).background(Tone.Raised), Alignment.Center) { Text("$number", color = Tone.Lamp, style = MaterialTheme.typography.labelLarge) }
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

/** One scene that develops with the steps: devices apart, a tunnel joins them, the TV lights up, light flows. */
@Composable
private fun Illustration(progressOf: () -> Float, modifier: Modifier) {
    val flow by rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "flow")
    val path = remember { Path() }
    val drawn = remember { Path() }
    val measure = remember { PathMeasure() }
    Canvas(modifier) {
        val progress = progressOf()
        val tunnel = progress.coerceIn(0f, 1f)
        val lit = (progress - 1f).coerceIn(0f, 1f)
        val near = (progress / 3f).coerceIn(0f, 1f)
        val u = minOf(size.width / 390f, size.height / 260f)
        val mid = center
        val tv = Size(196 * u, 112 * u)
        val tvAt = Offset(mid.x - 158 * u + 12 * u * near, mid.y - 92 * u)
        val phone = Size(56 * u, 112 * u)
        val phoneAt = Offset(mid.x + 104 * u - 12 * u * near, mid.y - 6 * u)
        val glowAt = Offset(tvAt.x + tv.width / 2, tvAt.y + tv.height / 2)
        val glow = 0.10f + 0.45f * lit
        drawCircle(Brush.radialGradient(listOf(Tone.Lamp.copy(alpha = glow), Color.Transparent), glowAt, 210 * u), 210 * u, glowAt)

        val from = Offset(tvAt.x + tv.width / 2, tvAt.y + tv.height + 12 * u)
        val to = Offset(phoneAt.x, phoneAt.y + phone.height * 0.62f)
        path.reset(); path.moveTo(from.x, from.y)
        path.cubicTo(from.x, from.y + 74 * u, to.x - 60 * u, to.y + 10 * u, to.x, to.y)
        measure.setPath(path, false)
        drawPath(path, Tone.Rim, style = Stroke(7 * u, cap = StrokeCap.Round))
        drawn.reset(); measure.getSegment(0f, measure.length * tunnel, drawn, true)
        drawPath(drawn, Tone.Lamp, style = Stroke(7 * u, cap = StrokeCap.Round))
        if (tunnel > 0.99f) repeat(3) {
            drawCircle(Tone.OnLamp, 2 * u, measure.getPosition(measure.length * ((flow + it / 3f) % 1f)))
        }

        drawRoundRect(Tone.Rim, tvAt, tv, CornerRadius(14 * u))
        drawRoundRect(lerp(Tone.Surface, Tone.Lamp, 0.85f * lit), tvAt + Offset(5 * u, 5 * u), Size(tv.width - 10 * u, tv.height - 10 * u), CornerRadius(10 * u))
        drawRoundRect(Tone.Rim, Offset(from.x - 26 * u, tvAt.y + tv.height + 6 * u), Size(52 * u, 6 * u), CornerRadius(3 * u))
        drawRoundRect(Tone.Text, phoneAt, phone, CornerRadius(13 * u))
        drawRoundRect(Tone.Room, phoneAt + Offset(4 * u, 4 * u), Size(phone.width - 8 * u, phone.height - 8 * u), CornerRadius(10 * u))
        val ring = Offset(phoneAt.x + phone.width / 2, phoneAt.y + phone.height * 0.62f)
        drawCircle(Tone.Raised, 17 * u, ring)
        drawCircle(lerp(Tone.Rim, Tone.Lamp, lit), 6.5f * u, ring)
        drawRoundRect(lerp(Tone.Raised, Tone.Lamp, 0.8f * lit), phoneAt + Offset(9 * u, 14 * u), Size(phone.width - 18 * u, 22 * u), CornerRadius(5 * u))
    }
}
