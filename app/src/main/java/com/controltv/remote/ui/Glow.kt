package com.controltv.remote.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** The light the TV throws into the room: a tiny copy of its picture, refreshed many times a second. */
class Ambient {
    var view: TextureView? = null
    /** Raised whenever the TV has drawn something new. */
    @Volatile var fresh = false
    /** Samples in a row that were black, which is what copy protection looks like. */
    var blackFor by mutableStateOf(0); private set
    /** Lights the room instead of the picture, while that is black. */
    var cover: Bitmap? = null
        set(value) { if (field !== value) { field = value; if (value != null) show(value) else fresh = true } }
    /** The picture's strongest colour. */
    var accent by mutableStateOf(Idle); private set

    internal val image = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    internal var version by mutableIntStateOf(0); private set

    private val sample = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    private val seen = IntArray(W * H)
    private val target = IntArray(W * H) { 0xFF0A1517.toInt() }
    private val shown = FloatArray(W * H * 3)
    private val out = IntArray(W * H)
    private var settled = false

    /** Until the live picture is here, the last one lights the room. */
    fun show(still: Bitmap) {
        val soft = if (still.config == Bitmap.Config.HARDWARE) still.copy(Bitmap.Config.ARGB_8888, false) else still
        take(Bitmap.createScaledBitmap(soft, W, H, true))
    }

    /** Reads the live picture if it changed. */
    fun look() {
        if (!fresh) { if (blackFor > 0) blackFor++; return }
        val source = view?.takeIf { it.isAvailable } ?: return
        fresh = false
        source.getBitmap(sample)
        sample.getPixels(seen, 0, W, 0, 0, W, H)
        // Subtitles still show over a film that may not be copied, so the lower part does not count.
        blackFor = if ((0 until W * (H * 2 / 3)).all { i -> seen[i].let { (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) } < 24 }) blackFor + 1 else 0
        if (cover == null) take(sample)
    }

    private fun take(bitmap: Bitmap) {
        bitmap.getPixels(target, 0, W, 0, 0, W, H)
        settled = false
    }

    /** Eases the light toward the picture. Slow enough that a flashing scene glows rather than strobes. */
    fun ease() {
        if (settled) return
        var furthest = 0f
        for (i in target.indices) {
            var pixel = 0xFF
            for (c in 0..2) {
                val goal = (target[i] shr (16 - 8 * c) and 255).toFloat()
                val at = i * 3 + c
                val step = (goal - shown[at]) * 0.22f
                shown[at] += step
                furthest = maxOf(furthest, abs(step))
                pixel = (pixel shl 8) or shown[at].roundToInt().coerceIn(0, 255)
            }
            out[i] = pixel
        }
        settled = furthest < 0.15f
        image.setPixels(out, 0, W, 0, 0, W, H)
        accent = strongest()
        version++
    }

    /** Averages the picture, weighting vivid pixels, then lifts it so dim scenes still give a soft glow. */
    private fun strongest(): Color {
        val sum = FloatArray(3)
        var total = 0f
        for (i in 0 until W * H) {
            val r = shown[i * 3]; val g = shown[i * 3 + 1]; val b = shown[i * 3 + 2]
            val weight = 20f + maxOf(r, g, b) - minOf(r, g, b)
            sum[0] += r * weight; sum[1] += g * weight; sum[2] += b * weight; total += weight * 255f
        }
        val peak = sum.max() / total
        if (peak < 0.04f) return Idle
        val lift = (0.85f / peak).coerceAtMost(4f) / total
        return Color((sum[0] * lift).coerceAtMost(1f), (sum[1] * lift).coerceAtMost(1f), (sum[2] * lift).coerceAtMost(1f))
    }

    /** The picture as it is now, to compare with later. */
    fun remember(): IntArray = target.clone()

    /** True once anything visible has changed since [before], such as the highlight moving to another item. */
    fun differs(before: IntArray): Boolean {
        var changed = 0
        for (i in target.indices) {
            val a = target[i]; val b = before[i]
            val by = abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))
            if (by > 18 && ++changed >= 2) return true
        }
        return false
    }

    companion object {
        val Idle = Color(0xFF3E9C97)
        internal const val W = 48
        internal const val H = 27
    }
}

/**
 * Spots when a direction key did nothing on the TV, by watching whether its picture reacts. Learns how long a
 * reaction normally takes over this link. Says nothing while a video plays, because then the picture always changes.
 */
class ListEnd {
    private var before: IntArray? = null
    private var since = 0L
    private var again = false
    private var usual = 350f

    fun moved(ambient: Ambient, now: Long) {
        if (before == null) { before = ambient.remember(); since = now } else again = true
    }

    /** Returns true at the moment it is clear that nothing moved. */
    fun reached(ambient: Ambient, now: Long): Boolean {
        val start = before ?: return false
        val waited = now - since
        if (ambient.differs(start)) {
            usual += (waited - usual) * 0.25f
            before = if (again) ambient.remember().also { since = now } else null
            again = false
            return false
        }
        if (waited < (usual * 1.7f + 120).coerceIn(300f, 1500f)) return false
        before = null
        again = false
        return true
    }
}

/**
 * The picture's colours spilling over the room around [stage]. Drawn very small and blurred, then enlarged, which
 * looks the same as blurring the full size and costs the phone almost nothing.
 */
@Composable
fun RoomGlow(ambient: Ambient, stage: () -> Rect, strength: () -> Float) = Box(
    Modifier.fillMaxSize().drawWithContent {
        drawContent()
        val from = stage()
        // Deeper toward the bottom, so that labels always sit on a dark background and the glass above still glows.
        drawRect(Brush.verticalGradient(0f to Tone.Room.copy(alpha = 0.42f), 0.5f to Tone.Room.copy(alpha = 0.66f), 1f to Tone.Room.copy(alpha = 0.92f), startY = from.bottom, endY = size.height))
    },
) {
    Box(
        Modifier.layout { measurable, constraints ->
            val w = constraints.maxWidth; val h = constraints.maxHeight
            val small = measurable.measure(Constraints.fixed(w / SHRINK, h / SHRINK))
            layout(w, h) { small.placeWithLayer(0, 0) { scaleX = SHRINK.toFloat(); scaleY = SHRINK.toFloat(); transformOrigin = TransformOrigin(0f, 0f); alpha = (0.62f * strength()).coerceIn(0f, 1f) } }
        }.blur(11.dp, BlurredEdgeTreatment.Unbounded).drawBehind {
            if (ambient.version < 0) return@drawBehind // read here, so only the drawing repeats
            val r = stage()
            val reach = Rect(r.left - r.width * 0.12f, r.top - r.height * 0.55f, r.right + r.width * 0.12f, r.bottom + r.height * 2.6f)
            drawImage(
                ambient.image.asImageBitmap(),
                dstOffset = IntOffset((reach.left / SHRINK).roundToInt(), (reach.top / SHRINK).roundToInt()),
                dstSize = IntSize((reach.width / SHRINK).roundToInt(), (reach.height / SHRINK).roundToInt()),
            )
        },
    )
}

private const val SHRINK = 8

/** Two soft pools of light, for screens without a picture. */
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
