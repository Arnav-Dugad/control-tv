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

/** A dark living room: near-black surfaces, warm lamp light for anything you can act on. */
object Tone {
    val Room = Color(0xFF0B0C0E)
    val Surface = Color(0xFF15171A)
    val Raised = Color(0xFF212429)
    val Rim = Color(0xFF34383F)
    val Text = Color(0xFFF2F0EC)
    val Muted = Color(0xFFA3A5AA)
    val Lamp = Color(0xFFFFB46B)
    val OnLamp = Color(0xFF2B1700)
    val Danger = Color(0xFFFF8478)
    val Good = Color(0xFF8FD6A0)
}

@OptIn(ExperimentalTextApi::class)
private fun hanken(weight: Int) =
    Font(R.font.hanken_grotesk, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

private val Hanken = FontFamily(hanken(400), hanken(500), hanken(600), hanken(700))

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) =
    TextStyle(fontFamily = Hanken, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.sp,
        lineBreak = if (size >= 21) LineBreak.Heading else LineBreak.Paragraph)

private val Type = Typography(
    displaySmall = style(36, 40, 700, -0.8),
    headlineMedium = style(28, 33, 700, -0.5),
    titleLarge = style(21, 26, 600, -0.2),
    titleMedium = style(17, 22, 600, -0.1),
    bodyLarge = style(17, 25, 400),
    bodyMedium = style(15, 22, 400),
    bodySmall = style(13, 18, 400),
    labelLarge = style(15, 20, 600),
    labelMedium = style(13, 16, 500),
    labelSmall = style(12, 15, 500),
)

@Composable
fun ControlTvTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Tone.Lamp, onPrimary = Tone.OnLamp,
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
