package com.controltv.remote.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.controltv.remote.CheckStep
import com.controltv.remote.R
import com.controltv.remote.TvViewModel

/** Follows the way to the TV one stop at a time, and says in plain words where it breaks and what to do. */
@Composable
fun CheckSheet(vm: TvViewModel, onPair: () -> Unit, onClose: () -> Unit) = Sheet("Connection check", { vm.closeCheck(); onClose() }) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    LaunchedEffect(Unit) { vm.runCheck() }
    val steps = vm.check.orEmpty()
    val good = steps.count { it.state == CheckStep.State.GOOD }
    val problem = steps.firstOrNull { it.state == CheckStep.State.PROBLEM }
    LaunchedEffect(good) { if (good in 1 until steps.size) haptics.tick() else if (good > 0) haptics.done() }
    LaunchedEffect(problem) { if (problem != null) haptics.thud() }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        steps.forEachIndexed { i, step -> Stop(step, last = i == steps.lastIndex) }
    }
    val running = problem == null && good < steps.size
    when (problem?.fix) {
        CheckStep.Fix.PAIR -> PrimaryButton("Pair with a code", Modifier.fillMaxWidth()) { vm.closeCheck(); onPair() }
        CheckStep.Fix.INTERNET -> PrimaryButton("Internet settings", Modifier.fillMaxWidth()) { context.startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
        null -> Unit
    }
    QuietButton(if (running) "Checking…" else "Check again", Modifier.fillMaxWidth()) { if (!running) vm.runCheck() }
}

/** One stop on the line from this phone to the TV. The line lights up as far as the check has got. */
@Composable
private fun Stop(step: CheckStep, last: Boolean) {
    val lit by animateFloatAsState(if (step.state == CheckStep.State.GOOD) 1f else 0f, tween(420), label = "line")
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) { if (step.state != CheckStep.State.WAITING) liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.width(36.dp).fillMaxHeight().drawBehind {
                if (last) return@drawBehind
                val x = size.width / 2; val from = 36.dp.toPx(); val width = 3.dp.toPx()
                drawLine(Tone.Rim, Offset(x, from), Offset(x, size.height), width)
                if (lit > 0f) drawLine(Tone.Light, Offset(x, from), Offset(x, from + (size.height - from) * lit), width)
            },
        ) {
            AnimatedContent(step.state, transitionSpec = { (fadeIn() + scaleIn(spring(0.5f, 500f), 0.6f)) togetherWith fadeOut(tween(100)) }, label = "stop") { state ->
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (state == CheckStep.State.GOOD) Tone.Light else Tone.Raised).drawBehind {
                        if (state == CheckStep.State.RUNNING) {
                            val w = 3.dp.toPx()
                            drawArc(Tone.Light, spin, 100f, false, Offset(w, w), Size(size.width - 2 * w, size.height - 2 * w), style = Stroke(w, cap = StrokeCap.Round))
                        }
                    },
                    Alignment.Center,
                ) {
                    if (state == CheckStep.State.GOOD) Icon(painterResource(R.drawable.ic_check), "Fine", Modifier.size(20.dp), tint = Tone.OnLight)
                    if (state == CheckStep.State.PROBLEM) Icon(painterResource(R.drawable.ic_close), "Problem", Modifier.size(20.dp), tint = Tone.Danger)
                }
            }
        }
        Column(Modifier.weight(1f).padding(top = 7.dp, bottom = 20.dp).animateContentSize(), Arrangement.spacedBy(3.dp)) {
            Text(step.name, color = if (step.state == CheckStep.State.WAITING) Tone.Muted else Tone.Text, style = MaterialTheme.typography.titleMedium)
            step.detail?.let { Text(it, color = if (step.state == CheckStep.State.PROBLEM) Tone.Danger else Tone.Muted, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
