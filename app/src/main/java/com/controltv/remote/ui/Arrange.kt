package com.controltv.remote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.GridKey
import com.controltv.remote.data.Hand
import com.controltv.remote.data.RemoteLayout
import com.controltv.remote.data.Section
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The remote on the workbench. Every change is kept at once. */
@Composable
fun ArrangeScreen(vm: TvViewModel, onClose: () -> Unit) {
    val layout = vm.layout
    val haptics = rememberHaptics()
    BackHandler(onBack = onClose)
    Column(
        Modifier.fillMaxSize().onTop().background(Tone.Room).roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.45f).safeDrawingPadding().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Your remote", style = MaterialTheme.typography.headlineMedium)
            PrimaryButton("Done", onClick = onClose)
        }
        Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 28.dp), Arrangement.spacedBy(14.dp)) {
            Text("Hold it in", style = MaterialTheme.typography.titleMedium)
            Segments(listOf(Hand.LEFT to "Left hand", Hand.BOTH to "Both hands", Hand.RIGHT to "Right hand"), layout.hand) { vm.changeLayout(layout.copy(hand = it)) }

            Text("Buttons", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium)
            Text("Hold a button, then drag it to its new place.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
            Arrangeable(layout.keys, 4, 70.dp, afterHold = true, name = { it.look(vm).caption }, onMove = { vm.changeLayout(vm.layout.copy(keys = it)) }) { key, _ ->
                val look = key.look(vm)
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().padding(top = 6.dp, end = 6.dp).clip(RoundedCornerShape(22.dp)).background(Tone.Raised).keySurface(RoundedCornerShape(22.dp)), Alignment.Center) {
                        Captioned(look.icon, look.caption, look.tint)
                    }
                    if (key != GridKey.MORE) Box(
                        Modifier.align(Alignment.TopEnd).size(28.dp).pressable("Take off the remote", shape = CircleShape, fill = Tone.Rim) { vm.changeLayout(vm.layout.copy(keys = vm.layout.keys - key)) },
                        Alignment.Center,
                    ) { Icon(painterResource(R.drawable.ic_minus), "Remove ${look.caption}", Modifier.size(16.dp), tint = Tone.Text) }
                }
            }
            AnimatedVisibility(layout.spare.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Tap to add", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        layout.spare.forEach { key ->
                            val look = key.look(vm)
                            Row(
                                Modifier.heightIn(min = 48.dp).pressable("Add to the remote", shape = CircleShape, fill = Tone.Glass) { vm.changeLayout(vm.layout.copy(keys = vm.layout.keys + key)) }.padding(start = 14.dp, end = 18.dp),
                                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                            ) {
                                Icon(painterResource(look.icon), null, Modifier.size(20.dp), tint = Tone.Light)
                                Text(look.caption, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            Text("Order from top to bottom", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium)
            Arrangeable(layout.sections, 1, 64.dp, afterHold = false, name = { it.title }, onMove = { vm.changeLayout(vm.layout.copy(sections = it)) }) { section, grab ->
                val on = section !in layout.hidden
                Row(Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(Tone.Raised).keySurface(RoundedCornerShape(22.dp)).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(grab.size(56.dp, 64.dp), Alignment.Center) { Icon(painterResource(R.drawable.ic_grip), null, tint = Tone.Muted) }
                    Text(section.title, Modifier.weight(1f), color = if (on) Tone.Text else Tone.Muted, style = MaterialTheme.typography.titleMedium)
                    Switch(
                        on, { haptics.tick(); vm.changeLayout(vm.layout.copy(hidden = if (it) vm.layout.hidden - section else vm.layout.hidden + section)) },
                        Modifier.semantics { contentDescription = "Show ${section.title}" },
                        // The keys hold the way back to this page.
                        enabled = section != Section.KEYS,
                        colors = SwitchDefaults.colors(uncheckedThumbColor = Tone.Text, uncheckedTrackColor = Tone.Surface, uncheckedBorderColor = Tone.Muted, disabledCheckedTrackColor = Tone.Light.copy(alpha = 0.35f), disabledCheckedThumbColor = Tone.Raised),
                    )
                }
            }
            if (layout != RemoteLayout()) QuietButton("Put everything back", Modifier.fillMaxWidth()) { vm.changeLayout(RemoteLayout()) }
        }
    }
}

private val Section.title get() = when (this) {
    Section.PAD -> "Pad and volume"
    Section.KEYS -> "Buttons"
    Section.PLAYING -> "Now playing"
    Section.APPS -> "App shortcuts"
}

/**
 * Equal cells in [columns] whose order can be changed by dragging. The one being dragged follows the finger, and the
 * others make room as it passes. With [afterHold] the whole cell can be grabbed after a long press; without it, only
 * the part that gets the modifier handed to [cell], and at once.
 */
@Composable
private fun <T : Any> Arrangeable(items: List<T>, columns: Int, height: Dp, afterHold: Boolean, name: (T) -> String, onMove: (List<T>) -> Unit, cell: @Composable (T, Modifier) -> Unit) {
    val gap = 10.dp
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val order by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    var held by remember { mutableStateOf<T?>(null) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = (maxWidth - gap * (columns - 1)) / columns
        val rows = (items.size + columns - 1) / columns
        val density = LocalDensity.current
        val stepX = with(density) { (width + gap).toPx() }
        val stepY = with(density) { (height + gap).toPx() }
        fun spot(i: Int) = Offset(i % columns * stepX, i / columns * stepY)
        Box(Modifier.fillMaxWidth().height((height + gap) * rows - gap))
        items.forEachIndexed { index, item ->
            key(item) {
                val at = remember { Animatable(spot(index), Offset.VectorConverter) }
                val lifted = held == item
                LaunchedEffect(index, lifted, stepX) { if (!lifted) at.animateTo(spot(index), spring(0.72f, 420f)) }
                val lift by animateFloatAsState(if (lifted) 1f else 0f, Bouncy, label = "lift")
                val grab = Modifier.pointerInput(stepX, stepY) {
                    var place = Offset.Zero
                    val start: (Offset) -> Unit = { place = at.value; held = item; haptics.hold() }
                    val end = { held = null; haptics.press() }
                    val drag = { by: Offset ->
                        place += by
                        val now = place
                        scope.launch { at.snapTo(now) }
                        val column = (now.x / stepX).roundToInt().coerceIn(0, columns - 1)
                        val row = (now.y / stepY).roundToInt().coerceAtLeast(0)
                        val to = (row * columns + column).coerceAtMost(order.lastIndex)
                        if (order.indexOf(item) != to) { haptics.tick(); move(order.toMutableList().apply { remove(item); add(to, item) }) }
                    }
                    if (afterHold) detectDragGesturesAfterLongPress(start, end, end) { change, by -> change.consume(); drag(by) }
                    else detectDragGestures(start, end, end) { change, by -> change.consume(); drag(by) }
                }
                fun nudge(by: Int): Boolean {
                    val to = order.indexOf(item) + by
                    if (to !in order.indices) return false
                    move(order.toMutableList().apply { remove(item); add(to, item) })
                    return true
                }
                Box(
                    Modifier.zIndex(if (lifted) 1f else 0f).offset { at.value.round() }.size(width, height)
                        .graphicsLayer { scaleX = 1f + 0.06f * lift; scaleY = scaleX }.shadow((14 * lift).coerceAtLeast(0f).dp, RoundedCornerShape(22.dp))
                        .then(if (afterHold) grab else Modifier)
                        .semantics {
                            contentDescription = name(item)
                            customActions = listOf(CustomAccessibilityAction("Move earlier") { nudge(-1) }, CustomAccessibilityAction("Move later") { nudge(1) })
                        },
                ) { cell(item, if (afterHold) Modifier else grab) }
            }
        }
    }
}
