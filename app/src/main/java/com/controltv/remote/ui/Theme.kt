package com.controltv.remote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.sp
import com.controltv.remote.R

/**
 * A room at dusk, lit by its TV. Keys are glass, so they take their colour from the picture; the app's own colours are
 * few, and each has one job: [Light] acts, [Candle] waits, [Danger] stops.
 */
object Tone {
    val Room = Color(0xFF051013)
    val Surface = Color(0xFF0C1D21)
    val Raised = Color(0xFF17313A)
    val Rim = Color(0xFF2C4C55)
    val Text = Color(0xFFF0F7F6)
    val Muted = Color(0xFFA5BCBE)
    val Light = Color(0xFFA6F0E1)
    val LightHigh = Color(0xFFE2FFF8)
    val OnLight = Color(0xFF05302B)
    val Candle = Color(0xFFFFD592)
    val Danger = Color(0xFFFF8E7A)
    val Good = Color(0xFF7BE3B4)

    /** Keys let the room's light through. */
    val Glass = Color.White.copy(alpha = 0.085f)
    val GlassPressed = Color.White.copy(alpha = 0.2f)
}

@OptIn(ExperimentalTextApi::class)
private fun mona(weight: Int, width: Float) = Font(
    R.font.mona_sans, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
)

private val Mona = FontFamily(listOf(400, 500, 600, 700).map { mona(it, 100f) })
/** Wide, like the titles at the start of a film. */
private val MonaWide = FontFamily(listOf(500, 600, 700).map { mona(it, 122f) })

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0, family: FontFamily = Mona) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.sp,
        lineBreak = if (size >= 20) LineBreak.Heading else LineBreak.Paragraph)

private val Type = Typography(
    displayMedium = style(44, 48, 600, -1.4, MonaWide),
    displaySmall = style(33, 38, 600, -0.9, MonaWide),
    headlineMedium = style(25, 31, 600, -0.5, MonaWide),
    titleLarge = style(20, 26, 600, -0.3, MonaWide),
    titleMedium = style(16, 22, 600, -0.1),
    bodyLarge = style(17, 25, 400),
    bodyMedium = style(15, 22, 400),
    bodySmall = style(13, 18, 400),
    labelLarge = style(15, 20, 600),
    labelMedium = style(13, 16, 500),
    labelSmall = style(11, 14, 500, 0.1),
)

@Composable
fun ControlTvTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Tone.Light, onPrimary = Tone.OnLight,
        background = Tone.Room, onBackground = Tone.Text,
        surface = Tone.Room, onSurface = Tone.Text,
        surfaceVariant = Tone.Raised, onSurfaceVariant = Tone.Muted,
        surfaceContainerLow = Tone.Surface, surfaceContainer = Tone.Surface, surfaceContainerHigh = Tone.Surface,
        outline = Tone.Rim, outlineVariant = Tone.Raised, error = Tone.Danger,
        inverseSurface = Tone.Raised, inverseOnSurface = Tone.Text,
    ),
    typography = Type,
    content = content,
)
