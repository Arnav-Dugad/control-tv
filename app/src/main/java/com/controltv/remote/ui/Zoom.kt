package com.controltv.remote.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.unit.toSize
import com.controltv.remote.scrcpy.ControlMessage

/** How closely the TV's picture is being looked at. Only this phone's view of it changes, not the TV. */
class Zoom {
    var scale by mutableFloatStateOf(1f); private set
    var pan by mutableStateOf(Offset.Zero); private set
    val on get() = scale > 1.01f

    /** Zooms by [factor] around [centre] and moves by [move], without showing anything beyond the picture's edge. */
    fun by(factor: Float, centre: Offset, move: Offset, size: Size) {
        val point = toPicture(centre, size)
        val next = (scale * factor).coerceIn(1f, MAX)
        val middle = Offset(size.width / 2, size.height / 2)
        val wanted = centre + move - middle - (point - middle) * next
        val x = (next - 1) * size.width / 2; val y = (next - 1) * size.height / 2
        scale = next
        pan = Offset(wanted.x.coerceIn(-x, x), wanted.y.coerceIn(-y, y))
    }

    /** The place in the whole picture that is shown at [at]. */
    fun toPicture(at: Offset, size: Size): Offset {
        val middle = Offset(size.width / 2, size.height / 2)
        return (at - middle - pan) / scale + middle
    }

    suspend fun reset() {
        val from = scale; val start = pan
        animate(0f, 1f, animationSpec = spring(1f, 420f)) { p, _ -> scale = from + (1f - from) * p; pan = lerp(start, Offset.Zero, p) }
    }

    companion object { const val MAX = 6f }
}

/**
 * One finger touches the TV, two fingers zoom. While zoomed in, sliding one finger moves around the picture and a tap
 * still touches the TV. A second finger always lands a little after the first, so the first waits a moment before it counts.
 */
internal suspend fun PointerInputScope.touchOrZoom(zoom: Zoom, onSettled: () -> Unit, touch: (action: Int, at: Offset) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val area = size.toSize()
        var last = down.position
        var touching = false
        var zooming = false
        var moving = false
        fun send(action: Int) = touch(action, zoom.toPicture(last, area))
        fun begin() { touching = true; send(ControlMessage.ACTION_DOWN) }
        try {
            while (true) {
                val event = try {
                    if (touching || zooming || moving) awaitPointerEvent() else withTimeout(if (zoom.on) 420 else 110) { awaitPointerEvent() }
                } catch (_: PointerEventTimeoutCancellationException) {
                    begin()
                    continue
                }
                event.changes.forEach { it.consume() }
                val fingers = event.changes.filter { it.pressed }
                if (zooming || (fingers.size > 1 && !touching)) {
                    zooming = true
                    if (fingers.isEmpty()) break
                    if (fingers.size > 1) zoom.by(event.calculateZoom(), event.calculateCentroid(useCurrent = false), event.calculatePan(), area)
                    else fingers.first().let { zoom.by(1f, it.position, it.positionChangeIgnoreConsumed(), area) }
                    continue
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!touching && !moving && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) { if (zoom.on) moving = true else begin() }
                last = change.position
                if (!change.pressed) { if (!touching && !moving) begin(); break }
                if (moving) zoom.by(1f, change.position, change.positionChangeIgnoreConsumed(), area)
                else if (touching) send(ControlMessage.ACTION_MOVE)
            }
        } finally {
            if (touching) send(ControlMessage.ACTION_UP)
            if (zooming && zoom.scale < 1.12f) onSettled()
        }
    }
}
