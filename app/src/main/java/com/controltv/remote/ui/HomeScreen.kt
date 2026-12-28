package com.controltv.remote.ui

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
import androidx.compose.ui.draw.clip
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
fun HomeScreen(vm: TvViewModel, shared: SharedTransitionScope, scope: AnimatedVisibilityScope, onAdd: () -> Unit, onLockChange: (Boolean) -> Unit) {
    var editing by remember { mutableStateOf<Tv?>(null) }
    var security by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf<Tv?>(null) }

    LazyVerticalGrid(
        GridCells.Adaptive(300.dp), Modifier.fillMaxSize().roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.5f),
        contentPadding = WindowInsets.safeDrawing.asPaddingValues().let {
            PaddingValues(20.dp, it.calculateTopPadding() + 20.dp, 20.dp, it.calculateBottomPadding() + 24.dp)
        },
        verticalArrangement = Arrangement.spacedBy(22.dp), horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your TVs", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
                RoundIcon(R.drawable.ic_lock, "Security", tint = if (vm.appLock) Tone.Lamp else Tone.Text) { security = true }
            }
        }
        if (Updater.state != Update.None) item(key = "update", span = { GridItemSpan(maxLineSpan) }) { UpdateCard(Modifier.animateItem()) }
        itemsIndexed(vm.tvs, key = { _, tv -> tv.id }) { i, tv ->
            Entrance(i, Modifier.animateItem()) {
                Column {
                    val frame = with(shared) {
                        Modifier.sharedBounds(rememberSharedContentState("tv-${tv.id}"), scope, boundsTransform = { _, _ -> spring(0.82f, 320f) })
                    }
                    TvPicture(vm, tv, Modifier.pressable("Connect") { vm.open(tv) }.then(frame))
                    Row(Modifier.padding(start = 6.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tv.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (tv.link != null) "Private link" else tv.host, color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        RoundIcon(R.drawable.ic_tune, "Edit ${tv.name}") { editing = tv }
                    }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().pressable(onClick = onAdd).border(1.dp, Tone.Rim, RoundedCornerShape(26.dp)).padding(20.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_plus), null, tint = Tone.Lamp)
                Text("Add a TV", style = MaterialTheme.typography.titleMedium)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            val context = LocalContext.current
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Version ${BuildConfig.VERSION_NAME}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                    QuietButton(if (Updater.checking) "Checking…" else "Check for updates") { Updater.check(context, asked = true) }
                }
                Text(stringResource(R.string.made_by), color = Tone.Lamp, style = MaterialTheme.typography.labelLarge)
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
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Tone.Surface).animateContentSize().padding(20.dp), Arrangement.spacedBy(12.dp)) {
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
private fun TvPicture(vm: TvViewModel, tv: Tv, modifier: Modifier) = Box(
    modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(26.dp))
        .background(Brush.radialGradient(listOf(Color(0xFF5B3D22), Tone.Surface), Offset(200f, 900f), 1100f)),
    Alignment.Center,
) {
    val still = vm.snapshots[tv.id]
    if (still != null) Image(still.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Icon(painterResource(R.drawable.ic_tv), null, Modifier.size(44.dp), tint = Tone.Lamp)
}
