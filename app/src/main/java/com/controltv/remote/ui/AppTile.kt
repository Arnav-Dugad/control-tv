package com.controltv.remote.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.scrcpy.AppPicture
import com.controltv.remote.scrcpy.TvApp
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.absoluteValue

private val BrandColors = mapOf(
    "youtube" to 0xFFE0322B, "netflix" to 0xFFC11119, "amazonvideo" to 0xFF1487C9, "hotstar" to 0xFF1C4FD6, "spotify" to 0xFF1C9C4B,
    "disney" to 0xFF1B3FA8, "sonyliv" to 0xFFC27A12, "jio" to 0xFFB3246B, "plex" to 0xFFB9831A, "apple" to 0xFF565A61,
)

fun TvApp.color(): Color =
    BrandColors.entries.firstOrNull { it.key in packageName }?.let { Color(it.value) }
        ?: Color.hsl((packageName.hashCode() % 360).absoluteValue.toFloat(), 0.38f, 0.36f)

private val TileShape = RoundedCornerShape(20.dp)

/** An app as it looks on the TV's own home screen. [onOpen] gets the tile's place on the screen, for the app to grow out of. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppTile(app: TvApp, picture: AppPicture?, modifier: Modifier = Modifier, pinned: Boolean = false, onPin: (() -> Unit)? = null, onOpen: (Rect) -> Unit) {
    val place = remember { Place() }
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    val depth = remember { KeyDepth() }
    LaunchedEffect(source) {
        source.interactions.collectLatest { if (it is PressInteraction.Press) depth.move(true) else if (it is PressInteraction.Release || it is PressInteraction.Cancel) depth.move(false) }
    }
    Box(
        modifier.aspectRatio(16f / 9).onGloballyPositioned { place.at = it.onScreen() }.sinking(depth).combinedClickable(
            source, null,
            onLongClickLabel = if (onPin == null) null else if (pinned) "Unpin" else "Pin",
            onLongClick = onPin?.let { { haptics.hold(); it() } },
        ) { haptics.firm(); onOpen(place.at) }
            .semantics(mergeDescendants = true) { contentDescription = app.name }
            .clip(TileShape).keySurface(TileShape, depth),
    ) {
        AppFace(app, picture)
        if (pinned) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(Tone.Room.copy(alpha = 0.75f)), Alignment.Center) {
            Icon(painterResource(R.drawable.ic_pin), "Pinned", Modifier.size(12.dp), tint = Tone.Light)
        }
    }
}

private class Place { var at = Rect.Zero }

/** The app's artwork. Until that has arrived, its name on a colour of its own. */
@Composable
fun AppFace(app: TvApp, picture: AppPicture?, modifier: Modifier = Modifier) {
    val color = remember(app.packageName) { app.color() }
    Box(modifier.fillMaxSize().background(Brush.linearGradient(listOf(color, lerp(color, Tone.Room, 0.45f))))) {
        Crossfade(picture, Modifier.fillMaxSize(), tween(400), label = "tile") { p ->
            val image = remember(p) { p?.bitmap?.asImageBitmap() }
            when {
                image == null -> Box(Modifier.fillMaxSize().padding(8.dp), Alignment.Center) { Name(app.name) }
                p!!.wide -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Column(Modifier.fillMaxSize().padding(6.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Image(image, null, Modifier.weight(1f, fill = false).heightIn(max = 32.dp).aspectRatio(1f))
                    Name(app.name, lines = 1)
                }
            }
        }
    }
}

@Composable
private fun Name(name: String, lines: Int = 2) =
    Text(name, style = MaterialTheme.typography.labelMedium, color = Color.White, textAlign = TextAlign.Center, maxLines = lines, overflow = TextOverflow.Ellipsis)
