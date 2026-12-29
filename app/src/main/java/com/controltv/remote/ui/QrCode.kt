package com.controltv.remote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/** Dark on light with a quiet border, which every camera can read, with softened dots and corners. */
@Composable
fun QrCode(text: String, label: String, modifier: Modifier = Modifier) {
    val code = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M, mapOf(EncodeHintType.CHARACTER_SET to "ISO-8859-1")).matrix }
    Canvas(modifier.semantics { contentDescription = label }) {
        val count = code.width
        val dot = size.minDimension / (count + 2 * QUIET)
        drawRoundRect(Paper, cornerRadius = CornerRadius(dot * 3))
        fun eye(x: Int, y: Int) {
            val at = Offset((x + QUIET) * dot, (y + QUIET) * dot)
            drawRoundRect(Ink, at, Size(dot * 7, dot * 7), CornerRadius(dot * 1.2f))
            drawRoundRect(Paper, at + Offset(dot, dot), Size(dot * 5, dot * 5), CornerRadius(dot * 0.6f))
            drawRoundRect(Ink, at + Offset(dot * 2, dot * 2), Size(dot * 3, dot * 3), CornerRadius(dot * 0.5f))
        }
        for (y in 0 until count) for (x in 0 until count) {
            val inEye = (x < 7 || x >= count - 7) && y < 7 || x < 7 && y >= count - 7
            if (inEye || code[x, y].toInt() != 1) continue
            val at = Offset((x + QUIET) * dot, (y + QUIET) * dot)
            drawRoundRect(Ink, at, Size(dot, dot), CornerRadius(dot * 0.3f))
            // Neighbours flow into each other, so no hairlines appear between them.
            if (x + 1 < count && code[x + 1, y].toInt() == 1) drawRect(Ink, at + Offset(dot / 2, 0f), Size(dot, dot))
            if (y + 1 < count && code[x, y + 1].toInt() == 1) drawRect(Ink, at + Offset(0f, dot / 2), Size(dot, dot))
        }
        eye(0, 0); eye(count - 7, 0); eye(0, count - 7)
    }
}

private const val QUIET = 4
private val Paper = Color(0xFFFFF6EA)
private val Ink = Color(0xFF17120C)
