package com.controltv.remote.ui

import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.controltv.remote.TvViewModel
import com.controltv.remote.scrcpy.ControlMessage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val Bouncy: SpringSpec<Float> = spring(dampingRatio = 0.55f, stiffness = 600f)

/** Clickable that sinks under the finger and ticks. */
fun Modifier.pressable(label: String? = null, enabled: Boolean = true, onClick: () -> Unit) = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, Bouncy, label = "press")
    val view = LocalView.current
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, null, enabled, onClickLabel = label, role = Role.Button) {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            onClick()
        }
}

/** Runs one press of a TV key: down, repeats while held, then up, exactly like a physical remote. */
suspend fun PointerInputScope.holdKeys(vm: TvViewModel, onPress: (Int?) -> Unit, codeAt: (androidx.compose.ui.geometry.Offset) -> Int) =
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val code = codeAt(down.position)
            onPress(code)
            vm.key(ControlMessage.ACTION_DOWN, code)
            val repeater = launch {
                delay(420)
                var count = 1
                while (true) { vm.key(ControlMessage.ACTION_DOWN, code, count++); delay(90) }
            }
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) break
                }
            } finally {
                repeater.cancel()
                onPress(null)
                vm.key(ControlMessage.ACTION_UP, code)
            }
        }
    }

@Composable
fun KeyButton(
    vm: TvViewModel, @DrawableRes icon: Int, label: String, code: Int, modifier: Modifier = Modifier,
    shape: Shape = CircleShape, color: Color = Tone.Surface, tint: Color = Tone.Text, text: String? = null,
) {
    var pressed by remember { mutableStateOf(false) }
    val view = LocalView.current
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, Bouncy, label = "key")
    val fill by animateColorAsState(if (pressed) Tone.Rim else color, tween(if (pressed) 40 else 260), label = "fill")
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(fill)
            .semantics { role = Role.Button; contentDescription = label; onClick { vm.press(code); true } }
            .pointerInput(code) {
                holdKeys(vm, {
                    pressed = it != null
                    if (pressed) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_PRESS)
                }) { code }
            },
        Alignment.Center,
    ) {
        if (text != null) Text(text, color = tint, style = MaterialTheme.typography.titleMedium)
        else Icon(painterResource(icon), null, tint = tint)
    }
}

@Composable
fun RoundIcon(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, tint: Color = Tone.Text, onClick: () -> Unit) = Box(
    modifier.size(48.dp).pressable(onClick = onClick).clip(CircleShape).background(Tone.Surface.copy(alpha = 0.85f)),
    Alignment.Center,
) { Icon(painterResource(icon), label, tint = tint) }

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val fill by animateColorAsState(if (enabled) Tone.Lamp else Tone.Raised, label = "primary")
    Box(
        modifier.heightIn(min = 54.dp).pressable(enabled = enabled, onClick = onClick).clip(CircleShape).background(fill)
            .padding(horizontal = 26.dp, vertical = 14.dp),
        Alignment.Center,
    ) { Text(text, color = if (enabled) Tone.OnLamp else Tone.Muted, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = Tone.Text, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).pressable(onClick = onClick).clip(CircleShape).border(1.dp, Tone.Rim, CircleShape)
        .padding(horizontal = 20.dp, vertical = 12.dp),
    Alignment.Center,
) { Text(text, color = color, style = MaterialTheme.typography.labelLarge) }

/** Segmented choice whose highlight slides between options. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val index = options.indexOfFirst { it.first == selected }
    val position by animateFloatAsState(index.coerceAtLeast(0).toFloat(), spring(0.75f, 500f), label = "segment")
    val view = LocalView.current
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(Tone.Raised).padding(4.dp)) {
        val width = maxWidth / options.size
        if (index >= 0) Box(
            Modifier.width(width).fillMaxHeight().graphicsLayer { translationX = position * width.toPx() }
                .clip(CircleShape).background(Tone.Lamp)
        )
        Row(Modifier.fillMaxSize().semantics { selectableGroup() }) {
            options.forEachIndexed { i, (value, label) ->
                val color by animateColorAsState(if (i == index) Tone.OnLamp else Tone.Text, label = "segment text")
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .clickable(role = Role.RadioButton) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            if (i != index) onSelect(value)
                        }
                        .semantics { this.selected = i == index },
                    Alignment.Center,
                ) { Text(label, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, placeholder: String? = null,
    keyboard: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default, isError: Boolean = false,
) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } },
    singleLine = true, isError = isError, keyboardOptions = keyboard, shape = RoundedCornerShape(18.dp),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = Tone.Surface,
    shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        content()
    }
}

/** Fades and lifts content in, one group after another. */
@Composable
fun Entrance(order: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(120L + order * 55L); progress.animateTo(1f, spring(0.8f, 260f)) }
    Box(modifier.graphicsLayer { alpha = progress.value.coerceIn(0f, 1f); translationY = (1 - progress.value) * 28.dp.toPx() }) { content() }
}

