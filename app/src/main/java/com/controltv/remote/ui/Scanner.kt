package com.controltv.remote.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.controltv.remote.R
import com.controltv.remote.link.PhoneLink
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/** Looks for the code on the TV's screen. Pictures are read on the phone and never kept. */
@Composable
fun Scanner(onFound: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptics = rememberHaptics()
    var allowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var refused by remember { mutableStateOf(false) }
    var broken by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf(false) } // a code, but not one of ours
    var request by remember { mutableStateOf<SurfaceRequest?>(null) }
    var found by remember { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(allowed) {
        if (!allowed) return@LaunchedEffect
        val worker = Executors.newSingleThreadExecutor()
        val preview = Preview.Builder().build().apply { setSurfaceProvider { request = it } }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(Sharp).build()
        val reader = QRCodeReader()
        analysis.setAnalyzer(worker) { image ->
            image.use {
                val text = reader.read(it) ?: return@use
                val id = PhoneLink.idFromCode(text)
                if (id == null) other = true else if (found == null) found = id
            }
        }
        try {
            val camera = ProcessCameraProvider.awaitInstance(context)
            try {
                camera.unbindAll()
                camera.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                awaitCancellation()
            } finally {
                camera.unbindAll()
            }
        } catch (e: CancellationException) {
            throw e // the scanner was closed
        } catch (e: IllegalArgumentException) {
            Log.w("Scanner", "No usable camera", e)
            broken = true
        } catch (e: IllegalStateException) {
            Log.w("Scanner", "Camera did not start", e)
            broken = true
        } finally {
            worker.shutdown()
        }
    }
    LaunchedEffect(found) { found?.let { haptics.done(); delay(480); onFound(it) } }

    Box(Modifier.fillMaxSize().background(Tone.Room)) {
        request?.let { CameraXViewfinder(it, Modifier.fillMaxSize()) }
        val breath by rememberInfiniteTransition(label = "breath").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
        val caught by animateFloatAsState(if (found != null) 1f else 0f, spring(0.55f, 380f), label = "caught")
        val ink by animateColorAsState(if (found != null) Tone.Good else Tone.Light, label = "frame")
        if (allowed && !broken) Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val side = minOf(size.width, size.height) * 0.68f * (1f + 0.025f * breath * (1f - caught) - 0.16f * caught)
            val at = Offset((size.width - side) / 2, (size.height - side) / 2 - size.height * 0.04f)
            val round = 34.dp.toPx()
            drawRect(Tone.Room.copy(alpha = 0.62f))
            drawRoundRect(Color.Black, at, Size(side, side), CornerRadius(round), blendMode = BlendMode.Clear)
            val stroke = Stroke(5.dp.toPx(), cap = StrokeCap.Round)
            val d = 2 * round
            listOf(Offset(0f, 0f) to 180f, Offset(side - d, 0f) to 270f, Offset(side - d, side - d) to 0f, Offset(0f, side - d) to 90f).forEach { (corner, angle) ->
                drawArc(ink, angle, 90f, false, at + corner, Size(d, d), style = stroke)
            }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth()) { RoundIcon(R.drawable.ic_close, "Close the scanner", Modifier.align(Alignment.CenterEnd), onClick = onClose) }
            Column(Modifier.widthIn(max = 420.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                val (title, body) = when {
                    found != null -> "Got it" to "Asking your TV…"
                    refused -> "The camera is not allowed" to "Allow it in the phone's settings, or go back and type the TV's ID."
                    broken -> "The camera did not start" to "Close other apps that use it, or go back and type the TV's ID."
                    other -> "That is a different code" to "Look for the one on the TV, in the Control TV app."
                    else -> "Point at the TV" to "Open Control TV on the TV and hold the code inside the frame."
                }
                Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(body, color = Tone.Text.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                if (refused) PrimaryButton("Open settings") { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
            }
        }
    }
}

/** From the sofa the code is small, and the usual size for this would blur it. */
private val Sharp = ResolutionSelector.Builder()
    .setResolutionStrategy(ResolutionStrategy(android.util.Size(1600, 1200), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()

private val Hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)

private fun QRCodeReader.read(image: ImageProxy): String? {
    val plane = image.planes[0] // brightness is all a QR code needs
    val stride = plane.rowStride
    val bytes = ByteArray(stride * image.height).also { plane.buffer.get(it, 0, minOf(it.size, plane.buffer.remaining())) }
    val source = PlanarYUVLuminanceSource(bytes, stride, image.height, 0, 0, image.width, image.height, false)
    return try { decode(BinaryBitmap(HybridBinarizer(source)), Hints).text } catch (_: ReaderException) { null } finally { reset() }
}
