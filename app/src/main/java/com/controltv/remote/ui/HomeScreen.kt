package com.controltv.remote.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.animateContentSize
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.BuildConfig
import com.controltv.remote.TvViewModel
import com.controltv.remote.Update
import com.controltv.remote.Updater
import com.controltv.remote.data.Tv

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun HomeScreen(vm: TvViewModel, shared: SharedTransitionScope, scope: AnimatedVisibilityScope, onAdd: () -> Unit, onGuide: () -> Unit, onLockChange: (Boolean) -> Unit) {
    var editing by remember { mutableStateOf<Tv?>(null) }
    var security by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf<Tv?>(null) }
    val context = LocalContext.current

    LazyVerticalGrid(
        GridCells.Adaptive(300.dp), Modifier.fillMaxSize().roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.6f),
        contentPadding = WindowInsets.safeDrawing.asPaddingValues().let {
            PaddingValues(20.dp, it.calculateTopPadding() + 18.dp, 20.dp, it.calculateBottomPadding() + 24.dp)
        },
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(if (vm.tvs.size == 1) "Your TV" else "Your TVs", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
                RoundIcon(R.drawable.ic_plus, "Add a TV", onClick = onAdd)
                RoundIcon(R.drawable.ic_lock, "Security", tint = if (vm.appLock) Tone.Light else Tone.Text) { security = true }
            }
        }
        // A single TV hangs at eye level.
        if (vm.tvs.size == 1) item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(44.dp)) }
        if (Updater.state != Update.None) item(key = "update", span = { GridItemSpan(maxLineSpan) }) { UpdateCard(Modifier.animateItem()) }
        itemsIndexed(vm.tvs, key = { _, tv -> tv.id }) { i, tv ->
            Entrance(i, Modifier.animateItem()) {
                val frame = with(shared) {
                    Modifier.sharedBounds(rememberSharedContentState("tv-${tv.id}"), scope, boundsTransform = { _, _ -> spring(0.82f, 320f) })
                }
                Box(Modifier.pressable("Connect") { vm.open(tv) }) { Halo(vm.snapshots[tv.id]); Column {
                    TvPicture(vm.snapshots[tv.id], frame)
                    // The TV stands on a dark, polished table: its picture shows in it, and so does its name.
                    Box(Modifier.fillMaxWidth()) {
                        Reflection(vm.snapshots[tv.id], Modifier.matchParentSize())
                        Row(Modifier.padding(start = 6.dp, top = 18.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                                Text(tv.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (tv.link != null) "Tap to connect, from anywhere" else tv.host, color = Tone.Text.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
                            }
                            RoundIcon(R.drawable.ic_tune, "Edit ${tv.name}") { editing = tv }
                        }
                    }
                } }
            }
        }
        if (!vm.guided) item(key = "guide", span = { GridItemSpan(maxLineSpan) }) {
            Entrance(vm.tvs.size, Modifier.animateItem()) {
                Row(
                    Modifier.fillMaxWidth().pressable(shape = RoundedCornerShape(26.dp), fill = Tone.Glass, onClick = onGuide).padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_swipe), null, tint = Tone.Light)
                    Column(Modifier.weight(1f)) {
                        Text("See the new gestures", style = MaterialTheme.typography.titleMedium)
                        Text("Swipe, pinch and slide, in one minute", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Box(Modifier.size(48.dp).pressable("Hide this", onClick = vm::guideSeen), Alignment.Center) { Icon(painterResource(R.drawable.ic_close), "Hide this", Modifier.size(20.dp), tint = Tone.Muted) }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                QuietButton(if (Updater.checking) "Checking…" else "Check for updates") { Updater.check(context, asked = true) }
                Text("Version ${BuildConfig.VERSION_NAME}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.made_by), color = Tone.Light, style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    editing?.let { EditSheet(vm, it, { editing = null; pairing = it }) { editing = null } }
    if (security) SecuritySheet(vm, onLockChange) { security = false }
    pairing?.let { PairSheet(vm, it) { pairing = null } }
}

@Composable
private fun UpdateCard(modifier: Modifier) {
    val context = LocalContext.current
    val state = Updater.state
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Tone.Glass).animateContentSize().padding(20.dp), Arrangement.spacedBy(12.dp)) {
        when (state) {
            is Update.Available -> {
                Text("Version ${state.release.version} is available", style = MaterialTheme.typography.titleMedium)
                PrimaryButton("Download ${(state.release.size + 999_999) / 1_000_000} MB", Modifier.fillMaxWidth()) { Updater.download(context, state.release) }
            }
            is Update.Downloading -> {
                Text("Getting version ${state.release.version}", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth(), trackColor = Tone.Raised)
            }
            is Update.Ready -> {
                Text("Version ${state.release.version} is ready", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (context.packageManager.canRequestPackageInstalls()) "It installs when you leave the app, or now. The app closes while it updates."
                    else "Android asks once to let this app install its own updates. After that they install by themselves.",
                    color = Tone.Muted, style = MaterialTheme.typography.bodyMedium,
                )
                PrimaryButton("Install now", Modifier.fillMaxWidth()) { Updater.install(context) }
            }
            is Update.Installing -> Text("Installing version ${state.release.version}…", style = MaterialTheme.typography.titleMedium)
            Update.None -> Unit
        }
    }
}

/** The TV as you last left it, or a softly lit empty screen before the first visit. */
@Composable
private fun TvPicture(still: Bitmap?, modifier: Modifier) = Box(
    modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(28.dp))
        .background(Brush.radialGradient(listOf(Color(0xFF1C5B60), Tone.Surface), Offset(200f, 900f), 1100f)),
    Alignment.Center,
) {
    if (still != null) Image(still.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Icon(painterResource(R.drawable.ic_tv), null, Modifier.size(44.dp), tint = Tone.Light)
}

/** The picture's light on the wall behind the TV. */
@Composable
private fun Halo(still: Bitmap?) {
    val picture = remember(still) { still?.asImageBitmap() } ?: return
    Image(
        picture, null, Modifier.fillMaxWidth().aspectRatio(16f / 9).graphicsLayer { scaleX = 1.04f; scaleY = 1.22f }.blur(46.dp, BlurredEdgeTreatment.Unbounded),
        contentScale = ContentScale.Crop, alpha = 0.5f, // on the layer it would cut the light off at the picture's edge
    )
}

/** The lower edge of the picture, upside down and out of focus, fading into the dark. */
@Composable
private fun Reflection(still: Bitmap?, modifier: Modifier) {
    val picture = remember(still) { still?.asImageBitmap() } ?: return
    Box(
        modifier.padding(top = 5.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)), blendMode = BlendMode.DstIn)
        }.clipToBounds(),
    ) {
        Image(
            picture, null, Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).graphicsLayer { scaleY = -1f }.blur(5.dp),
            contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter,
        )
    }
}
