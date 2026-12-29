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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.controltv.remote.Link
import com.controltv.remote.TvViewModel
import com.controltv.remote.scrcpy.ControlMessage
import kotlinx.coroutines.delay

@Composable
fun Stage(vm: TvViewModel, ambient: Ambient, still: Bitmap?, modifier: Modifier = Modifier, onPair: () -> Unit, onCheck: () -> Unit) {
    LaunchedEffect(vm.hasPicture) {
        var sinceSaved = 0
        while (vm.hasPicture) {
            delay(SAMPLE_MS)
            ambient.look()
            // Leaving saves the last picture; this is for when the phone is cut off before that.
            if (++sinceSaved * SAMPLE_MS >= 60_000) { sinceSaved = 0; vm.currentFrame?.invoke()?.let(vm::keepSnapshot) }
        }
    }
    LaunchedEffect(still, vm.hasPicture) { if (!vm.hasPicture) still?.let(ambient::show) }
    LaunchedEffect(Unit) { while (true) { delay(SAMPLE_MS / 2); ambient.ease() } }
    DisposableEffect(vm) {
        val frame = {
            val (w, h) = vm.videoSize
            ambient.view?.takeIf { it.isAvailable && ambient.blackFor == 0 }?.getBitmap(minOf(w, 1280), minOf(w, 1280) * h / w)
        }
        vm.currentFrame = frame
        onDispose { if (vm.currentFrame === frame) vm.currentFrame = null }
    }
    // A TV that was just connected arrives as the lit screen it was during setup, and its picture appears out of that light.
    val arrival = remember { Animatable(if (vm.justJoined) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!vm.justJoined) return@LaunchedEffect
        vm.justJoined = false
        arrival.animateTo(0f, tween(1300, 350, FastOutSlowInEasing))
    }
    Box(modifier.background(Color.Black).drawWithContent { drawContent(); if (arrival.value > 0f) drawRect(Tone.Lamp, alpha = arrival.value) }, Alignment.Center) {
        if (vm.mirror) Picture(vm, ambient)
        AnimatedVisibility(!vm.hasPicture || !vm.mirror, enter = fadeIn(tween(160)), exit = fadeOut(tween(650, easing = LinearOutSlowInEasing))) { Waiting(vm, still, onPair, onCheck) }
        AnimatedVisibility(
            vm.hasPicture && ambient.blackFor > 5000 / SAMPLE_MS && !vm.floating,
            Modifier.align(Alignment.BottomCenter).padding(10.dp), enter = fadeIn() + slideInVertically { it }, exit = fadeOut(),
        ) { Pill("Picture is dark or copy-protected. The remote still works.") }
    }
}

private const val SAMPLE_MS = 66L

@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.clip(RoundedCornerShape(18.dp)).background(Tone.Room.copy(alpha = 0.82f)).padding(horizontal = 14.dp, vertical = 8.dp),
    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
)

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
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) { ambient.fresh = true }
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

/**
 * The last picture, there from the first moment. It is paler than life until the live one fades in over it, so the two
 * are never confused. Words only appear when something needs to be said.
 */
@Composable
private fun Waiting(vm: TvViewModel, still: Bitmap?, onPair: () -> Unit, onCheck: () -> Unit) {
    val link = vm.link
    val picture = remember(still) { still?.asImageBitmap() }
    val calm = picture != null && vm.mirror && (link is Link.Connecting || link is Link.On)
    val clear by animateFloatAsState(if (calm) 1f else 0f, tween(500), label = "clear")
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(calm) { slow = false; if (calm) { delay(5000); slow = true } }
    Box(Modifier.fillMaxSize().background(Tone.Surface)) {
        picture?.let {
            Image(
                it, null, Modifier.fillMaxSize().blur(18.dp * (1f - clear)).graphicsLayer { alpha = 0.24f + 0.52f * clear }, contentScale = ContentScale.Crop,
                colorFilter = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.55f) }) },
            )
        }
        if (link is Link.Connecting || (link is Link.On && vm.mirror)) Sweep()
        if (calm) AnimatedVisibility(slow && !vm.floating, Modifier.align(Alignment.BottomCenter).padding(12.dp), enter = fadeIn() + slideInVertically { it }, exit = fadeOut()) {
            Pill((link as? Link.Connecting)?.message ?: "Starting the picture…")
        }
        else AnimatedContent(link to vm.mirror, Modifier.align(Alignment.Center).padding(20.dp), label = "stage message") { (state, mirror) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val text = when {
                    state is Link.Connecting -> state.message
                    state is Link.Failed -> state.message
                    state is Link.Busy -> "${state.by} has the remote right now. You get it when it is free."
                    state == Link.Off -> "Disconnected"
                    !mirror -> "Picture is off to save data"
                    else -> "Starting the picture…"
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                if (vm.floating) return@Column
                if (state is Link.Failed) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    QuietButton("What's wrong?", onClick = onCheck)
                    if (state.canPair) PrimaryButton("Pair with a code", onClick = onPair) else PrimaryButton("Try again", onClick = vm::connect)
                }
                else if (state is Link.Busy) PrimaryButton("Take over", onClick = vm::takeOver)
                else if (state == Link.Off) PrimaryButton("Try again", onClick = vm::connect)
                else if (state is Link.On && !mirror) QuietButton("Show picture") { vm.changeMirror(true) }
            }
        }
    }
}

/** A soft band of lamp light passing over the picture while it wakes up. */
@Composable
private fun Sweep() {
    val sweep by rememberInfiniteTransition(label = "sweep").animateFloat(
        -0.4f, 1.4f, infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing)), label = "sweep",
    )
    Box(Modifier.fillMaxSize().drawBehind {
        val x = size.width * sweep
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, Tone.Lamp.copy(alpha = 0.26f), Color.Transparent),
                Offset(x - size.width * 0.3f, 0f), Offset(x + size.width * 0.3f, size.height * 0.4f),
            )
        )
    })
}
