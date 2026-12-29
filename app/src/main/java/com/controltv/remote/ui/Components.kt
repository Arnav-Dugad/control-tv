package com.controltv.remote.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.controltv.remote.TvViewModel
import com.controltv.remote.scrcpy.ControlMessage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

val Bouncy: SpringSpec<Float> = spring(dampingRatio = 0.55f, stiffness = 600f)

/** How far a key is pressed in, from 0 to 1. Even the quickest tap goes all the way down before it springs back. */
class KeyDepth {
    private val travel = Animatable(0f)
    val value get() = travel.value

    suspend fun move(down: Boolean) {
        if (down || travel.value in 0.02f..0.85f) travel.animateTo(1f, tween(45, easing = LinearOutSlowInEasing))
        if (!down) travel.animateTo(0f, spring(0.42f, 560f))
    }
}

@Composable
fun rememberKeyDepth(pressed: Boolean) = remember { KeyDepth() }.also { LaunchedEffect(pressed) { it.move(pressed) } }

/** Sinks and shrinks with [depth], away from the finger. */
fun Modifier.sinking(depth: KeyDepth, by: Float = 0.07f) = graphicsLayer {
    val scale = 1f - by * depth.value
    scaleX = scale; scaleY = scale
    translationY = 1.5.dp.toPx() * depth.value
}

/** Light catches the upper edge of a key at rest; pressed in, its rim throws a shadow over it instead. */
fun Modifier.keySurface(shape: Shape, depth: KeyDepth? = null) = this
    .innerShadow(shape) {
        val d = depth?.value?.coerceIn(0f, 1f) ?: 0f
        color = Color.White.copy(alpha = 0.13f * (1f - d)); radius = 1.5.dp.toPx(); offset = Offset(0f, 1.dp.toPx())
    }
    .innerShadow(shape) {
        val d = depth?.value?.coerceIn(0f, 1f) ?: 0f
        color = Color.Black.copy(alpha = 0.6f * d); radius = 9.dp.toPx(); offset = Offset(0f, 4.dp.toPx())
    }

/** Clickable that presses in under the finger, springs back, and can be felt. With [shape], it also looks like a key. */
fun Modifier.pressable(label: String? = null, enabled: Boolean = true, shape: Shape? = null, fill: Color = Color.Unspecified, onClick: () -> Unit) = composed {
    val source = remember { MutableInteractionSource() }
    val depth = remember { KeyDepth() }
    LaunchedEffect(source) {
        source.interactions.collectLatest { if (it is PressInteraction.Press) depth.move(true) else if (it is PressInteraction.Release || it is PressInteraction.Cancel) depth.move(false) }
    }
    val haptics = rememberHaptics()
    sinking(depth).clickable(source, null, enabled, onClickLabel = label, role = Role.Button) { haptics.firm(); onClick() }
        .then(if (shape == null) Modifier else Modifier.clip(shape).background(fill).keySurface(shape, depth))
}

/** Runs one press of a TV key: down, repeats while held, then up, exactly like a physical remote. */
suspend fun PointerInputScope.holdKeys(vm: TvViewModel, onPress: (Int?) -> Unit, codeAt: (Offset) -> Int) =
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

/** An icon with its name under it, for keys that not everybody knows by sight. */
@Composable
fun Captioned(@DrawableRes icon: Int, caption: String, tint: Color = Tone.Text) = Column(
    Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
) {
    AnimatedContent(icon, transitionSpec = { (fadeIn(tween(180)) + scaleIn(Bouncy, 0.6f)) togetherWith fadeOut(tween(80)) }, label = "icon") { Icon(painterResource(it), null, Modifier.size(23.dp), tint = tint) }
    AnimatedContent(caption, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(80)) }, label = "caption") {
        Text(it, color = Tone.Text.copy(alpha = 0.78f), style = MaterialTheme.typography.labelSmall, maxLines = 1, autoSize = shrinkFrom(11))
    }
}

@Composable
fun KeyButton(
    vm: TvViewModel, @DrawableRes icon: Int, label: String, code: Int, modifier: Modifier = Modifier,
    shape: Shape = CircleShape, color: Color = Tone.Glass, tint: Color = Tone.Text, text: String? = null, raised: Boolean = true, caption: String? = null,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val depth = rememberKeyDepth(pressed)
    val fill by animateColorAsState(if (pressed) Tone.GlassPressed else color, tween(if (pressed) 40 else 260), label = "fill")
    Box(
        modifier
            .sinking(depth)
            .clip(shape).background(fill).then(if (raised) Modifier.keySurface(shape, depth) else Modifier)
            .semantics { role = Role.Button; contentDescription = label; onClick { vm.press(code); true } }
            .pointerInput(code) {
                holdKeys(vm, {
                    pressed = it != null
                    if (pressed) haptics.press()
                }) { code }
            },
        Alignment.Center,
    ) {
        if (text != null) Text(text, Modifier.padding(horizontal = 6.dp), color = tint, style = MaterialTheme.typography.titleMedium, maxLines = 1, autoSize = shrinkFrom(16))
        else if (caption != null) Captioned(icon, caption, tint)
        else Icon(painterResource(icon), null, tint = tint)
    }
}

@Composable
fun RoundIcon(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, tint: Color = Tone.Text, onClick: () -> Unit) = Box(
    modifier.size(48.dp).pressable(shape = CircleShape, fill = Tone.Glass, onClick = onClick),
    Alignment.Center,
) { Icon(painterResource(icon), label, tint = tint) }

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val fill by animateColorAsState(if (enabled) Tone.Light else Tone.Raised, label = "primary")
    Box(
        modifier.heightIn(min = 54.dp).pressable(enabled = enabled, shape = CircleShape, fill = fill, onClick = onClick)
            .padding(horizontal = 26.dp, vertical = 14.dp),
        Alignment.Center,
    ) { Text(text, color = if (enabled) Tone.OnLight else Tone.Muted, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = Tone.Text, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).pressable(onClick = onClick).clip(CircleShape).background(Tone.Glass).keySurface(CircleShape)
        .padding(horizontal = 20.dp, vertical = 12.dp),
    Alignment.Center,
) { Text(text, color = color, style = MaterialTheme.typography.labelLarge) }

/** For words in a fixed space: as large as asked for, but never cut off. */
@Composable
fun shrinkFrom(size: Int) = TextAutoSize.StepBased(9.sp, size.sp, 0.5.sp)

/** Segmented choice whose highlight slides between options. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val index = options.indexOfFirst { it.first == selected }
    val position by animateFloatAsState(index.coerceAtLeast(0).toFloat(), spring(0.75f, 500f), label = "segment")
    val haptics = rememberHaptics()
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(Tone.Room.copy(alpha = 0.5f)).padding(4.dp)) {
        val width = maxWidth / options.size
        if (index >= 0) Box(
            Modifier.width(width).fillMaxHeight().graphicsLayer { translationX = position * width.toPx() }
                .clip(CircleShape).background(Tone.Light).keySurface(CircleShape)
        )
        Row(Modifier.fillMaxSize().semantics { selectableGroup() }) {
            options.forEachIndexed { i, (value, label) ->
                val color by animateColorAsState(if (i == index) Tone.OnLight else Tone.Text, label = "segment text")
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .clickable(role = Role.RadioButton) {
                            haptics.tick()
                            if (i != index) onSelect(value)
                        }
                        .semantics { this.selected = i == index },
                    Alignment.Center,
                ) { Text(label, Modifier.padding(horizontal = 3.dp), color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1, autoSize = shrinkFrom(13)) }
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
    contentColor = Tone.Text,
    scrimColor = Tone.Room.copy(alpha = 0.6f),
    shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        content()
    }
}

/** Under another page: still visible while that one moves, but no longer there for a screen reader. */
fun Modifier.covered(by: Boolean) = if (by) clearAndSetSemantics {} else this

/** For a page on top of others: touches between its controls do not fall through. */
fun Modifier.onTop() = pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }

/** A rectangle on its way from this one to [to], for things that grow out of one place into another. */
fun Rect.toward(to: Rect, progress: Float) = lerp(this, to, progress)

/** Where something is in the window, whichever window it belongs to. */
fun LayoutCoordinates.onScreen() = Rect(positionOnScreen(), size.toSize())

/** Fades and lifts content in, one group after another. */
@Composable
fun Entrance(order: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(120L + order * 55L); progress.animateTo(1f, spring(0.8f, 260f)) }
    Box(modifier.graphicsLayer { alpha = progress.value.coerceIn(0f, 1f); translationY = (1 - progress.value) * 28.dp.toPx() }) { content() }
}

