package com.controltv.remote.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel

/** Listens with the phone's own speech service. [onWords] gets the whole sentence so far, which may still change. */
private class Listener(private val context: Context, private val onWords: (String) -> Unit) : RecognitionListener {
    var listening by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null); private set
    /** Loudness of the voice, 0 to 1. */
    var level by mutableFloatStateOf(0f); private set
    private var recognizer: SpeechRecognizer? = null

    fun start() {
        problem = null
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            problem = "This phone has no speech service. Install “Speech Recognition & Synthesis” by Google from the Play Store."
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(this)
            it.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            )
        }
        listening = true
    }

    fun finish() { recognizer?.stopListening(); level = 0f }
    fun close() { recognizer?.destroy(); recognizer = null; listening = false; level = 0f }

    private fun words(results: Bundle?) {
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onWords)
    }

    override fun onPartialResults(partialResults: Bundle?) = words(partialResults)
    override fun onResults(results: Bundle?) { words(results); listening = false; level = 0f }
    override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
    override fun onError(error: Int) {
        listening = false
        level = 0f
        problem = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nothing was heard. Tap the microphone and speak close to the phone."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "The speech service needs a better internet connection. Tap the microphone to try again."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Your phone's language is not available for speech yet. Download it in the phone's voice input settings."
            else -> "Listening stopped. Tap the microphone to try again."
        }
    }
    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() { level = 0f }
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}

/** Speak, and the words appear on the TV as they are recognised. */
@Composable
fun VoiceSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("Speak to type", onClose) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var text by remember { mutableStateOf("") }
    var kept by remember { mutableStateOf("") } // from earlier turns, so more can be added
    var refused by remember { mutableStateOf(false) }
    val listener = remember {
        Listener(context) { heard ->
            val now = if (kept.isEmpty()) heard else "$kept $heard"
            vm.typed(text, now)
            text = now
        }
    }
    DisposableEffect(Unit) { onDispose { listener.close() } }
    fun listen() { kept = text; haptics.press(); listener.start() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() else refused = true }
    fun begin() { if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { refused = false; listen() } else ask.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(Unit) { begin() }

    val message = when {
        refused -> "Control TV may not use the microphone. Allow it in the phone's settings to speak."
        listener.problem != null -> listener.problem!!
        text.isNotEmpty() -> text
        listener.listening -> "Listening…"
        else -> "Select a search box on the TV, then speak."
    }
    val calm = text.isEmpty() || refused || listener.problem != null
    Text(
        message, Modifier.fillMaxWidth().heightIn(min = 66.dp).animateContentSize().semantics { liveRegion = LiveRegionMode.Polite }.wrapContentHeight(),
        color = if (refused || listener.problem != null) Tone.Danger else if (calm) Tone.Muted else Tone.Text,
        style = if (calm) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
    )
    Box(Modifier.fillMaxWidth().height(172.dp), Alignment.Center) {
        val loud by animateFloatAsState(listener.level, spring(0.6f, 260f), label = "voice")
        val awake by animateFloatAsState(if (listener.listening) 1f else 0f, tween(300), label = "awake")
        val breath by rememberInfiniteTransition(label = "breath").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
        val fill by animateColorAsState(if (listener.listening) Tone.Light else Tone.Raised, label = "mic")
        Box(
            Modifier.size(84.dp).drawBehind {
                val base = size.minDimension / 2
                listOf(0.30f to 0.95f, 0.18f to 0.62f, 0.10f to 0.30f).forEachIndexed { i, (alpha, reach) ->
                    drawCircle(Tone.Light.copy(alpha = alpha * awake), base * (1f + awake * ((0.10f + 0.05f * breath) * (3 - i) * 0.6f + loud * reach)))
                }
            }.pressable(shape = CircleShape, fill = fill) { if (listener.listening) listener.finish() else begin() }
                .semantics { contentDescription = if (listener.listening) "Stop listening" else "Speak again" },
            Alignment.Center,
        ) {
            AnimatedContent(listener.listening, label = "mic icon") {
                Icon(painterResource(R.drawable.ic_mic), null, Modifier.size(32.dp), tint = if (it) Tone.OnLight else Tone.Light)
            }
        }
    }
    if (refused) PrimaryButton("Open settings", Modifier.fillMaxWidth()) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
    else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        QuietButton("Clear", Modifier.weight(1f)) { listener.close(); vm.typed(text, ""); text = ""; kept = "" }
        PrimaryButton("Search on TV", Modifier.weight(2f), text.isNotEmpty()) { listener.close(); vm.press(KeyEvent.KEYCODE_ENTER); onClose() }
    }
}
