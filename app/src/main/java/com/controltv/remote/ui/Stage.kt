package com.controltv.remote.ui

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.controltv.remote.Link
import com.controltv.remote.TvViewModel
import com.controltv.remote.scrcpy.ControlMessage
import kotlinx.coroutines.delay

/** Light the TV throws into the room, sampled from its live picture. */
class Ambient {
    var left by mutableStateOf(Idle)
    var right by mutableStateOf(Idle)
    var blackFor by mutableStateOf(0)
    var view: TextureView? = null

    fun sample() {
        val bitmap = view?.takeIf { it.isAvailable }?.getBitmap(16, 9) ?: return
        val px = IntArray(16 * 9).also { bitmap.getPixels(it, 0, 16, 0, 0, 16, 9) }
        bitmap.recycle()
        blackFor = if (px.all { (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) < 24 }) blackFor + 1 else 0
        left = light(px) { it < 8 }
        right = light(px) { it >= 8 }
    }

    /** Averages one half, weighting vivid pixels, then lifts it so dim scenes still give a soft glow. */
    private inline fun light(px: IntArray, inHalf: (Int) -> Boolean): Color {
        var r = 0f; var g = 0f; var b = 0f; var total = 0f
        px.forEachIndexed { i, c ->
            if (inHalf(i % 16)) {
                val cr = (c shr 16 and 255) / 255f; val cg = (c shr 8 and 255) / 255f; val cb = (c and 255) / 255f
                val weight = 0.08f + maxOf(cr, cg, cb) - minOf(cr, cg, cb)
                r += cr * weight; g += cg * weight; b += cb * weight; total += weight
            }
        }
        val peak = maxOf(r, g, b) / total
        if (peak < 0.04f) return Idle
        val lift = (0.85f / peak).coerceAtMost(4f)
        return Color((r / total * lift).coerceAtMost(1f), (g / total * lift).coerceAtMost(1f), (b / total * lift).coerceAtMost(1f))
    }

    companion object { val Idle = Color(0xFF9A6A3C) }
}

@Composable
fun Stage(vm: TvViewModel, ambient: Ambient, still: Bitmap?, modifier: Modifier = Modifier, onPair: () -> Unit) {
    LaunchedEffect(vm.hasPicture) {
        ambient.blackFor = 0
        var tick = 0
        while (vm.hasPicture) {
            delay(500)
            ambient.sample()
            if (tick++ % 30 == 3 && ambient.blackFor == 0) {
                val (w, h) = vm.videoSize
                ambient.view?.takeIf { it.isAvailable }?.getBitmap(640, 640 * h / w)?.let(vm::keepSnapshot)
            }
        }
    }
    Box(modifier.background(Color.Black), Alignment.Center) {
        if (vm.mirror) Picture(vm, ambient)
        AnimatedVisibility(!vm.hasPicture || !vm.mirror, enter = fadeIn(tween(200)), exit = fadeOut(tween(500))) { Waiting(vm, still, onPair) }
        AnimatedVisibility(
            vm.hasPicture && ambient.blackFor > 10,
            Modifier.align(Alignment.BottomCenter).padding(10.dp), enter = fadeIn() + slideInVertically { it }, exit = fadeOut(),
        ) {
            Text(
                "Picture is dark or copy-protected. The remote still works.",
                Modifier.clip(CircleShape).background(Tone.Raised).padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun Picture(vm: TvViewModel, ambient: Ambient) {
    val (w, h) = vm.videoSize
    AndroidView(
        factory = { context ->
            TextureView(context).also { view ->
                ambient.view = view
                view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var surface: Surface? = null
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        surface = Surface(texture).also(vm.renderer::attach)
                    }
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        surface?.let { vm.renderer.detach(it); it.release() }
                        surface = null
                        return true
                    }
                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
            }
        },
        modifier = Modifier.aspectRatio(w.toFloat() / h).semantics { contentDescription = "TV screen, touch to interact" }
            .pointerInput(w, h) {
                fun send(action: Int, at: Offset) =
                    vm.touch(action, (at.x / size.width * w).toInt(), (at.y / size.height * h).toInt())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var last = down.position
                    send(ControlMessage.ACTION_DOWN, last)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            last = change.position
                            change.consume()
                            if (!change.pressed) break
                            send(ControlMessage.ACTION_MOVE, last)
                        }
                    } finally {
                        send(ControlMessage.ACTION_UP, last)
                    }
                }
            },
    )
}

/** Shows the last known picture, dimmed, with a slow sweep of light until the live one arrives. */
@Composable
private fun Waiting(vm: TvViewModel, still: Bitmap?, onPair: () -> Unit) {
    val link = vm.link
    val dim by animateFloatAsState(if (link is Link.Connecting) 0.34f else 0.18f, tween(500), label = "dim")
    Box(Modifier.fillMaxSize().background(Tone.Surface)) {
        still?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().blur(18.dp).graphicsLayer { alpha = dim }, contentScale = ContentScale.Crop) }
        if (link is Link.Connecting) {
            val sweep by rememberInfiniteTransition(label = "sweep").animateFloat(
                -0.4f, 1.4f, infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing)), label = "sweep",
            )
            Box(Modifier.fillMaxSize().drawWithContent {
                val x = size.width * sweep
                drawRect(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Tone.Lamp.copy(alpha = 0.22f), Color.Transparent), x - size.width * 0.3f, x + size.width * 0.3f,
                    )
                )
            })
        }
        AnimatedContent(link to vm.mirror, Modifier.align(Alignment.Center).padding(20.dp), label = "stage message") { (state, mirror) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val text = when {
                    state is Link.Connecting -> state.message
                    state is Link.Failed -> state.message
                    state == Link.Off -> "Disconnected"
                    !mirror -> "Picture is off to save data"
                    else -> "Starting the picture…"
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                if (state is Link.Failed && state.canPair) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    QuietButton("Try again", onClick = vm::connect)
                    PrimaryButton("Pair with a code", onClick = onPair)
                }
                else if (state is Link.Failed || state == Link.Off) PrimaryButton("Try again", onClick = vm::connect)
                else if (state is Link.On && !mirror) QuietButton("Show picture") { vm.changeMirror(true) }
            }
        }
    }
}

/** Two soft pools of the TV's light behind the picture. */
fun Modifier.roomLight(left: Color, right: Color, centerY: Float, strength: Float) = drawWithContent {
    val radius = size.maxDimension * 0.52f
    listOf(0.12f to left, 0.88f to right).forEach { (x, color) ->
        val at = Offset(size.width * x, centerY)
        drawCircle(
            Brush.radialGradient(
                0f to lerp(Tone.Room, color, 0.42f * strength), 0.55f to lerp(Tone.Room, color, 0.12f * strength).copy(alpha = 0.5f),
                1f to Color.Transparent, center = at, radius = radius,
            ),
            radius, at,
        )
    }
    drawContent()
}
