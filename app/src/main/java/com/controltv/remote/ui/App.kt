package com.controltv.remote.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.Updater

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ControlTvApp(vm: TvViewModel, onUnlock: () -> Unit, onFullscreen: (Boolean) -> Unit, onLockChange: (Boolean) -> Unit) = ControlTvTheme {
    var fullscreen by remember { mutableStateOf(false) }
    var addingTv by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val window = LocalActivity.current?.window

    LaunchedEffect(vm.notice) {
        vm.notice?.let { snackbar.showSnackbar(it); vm.notice = null }
    }
    LaunchedEffect(Updater.notice) {
        Updater.notice?.let { vm.notice = it; Updater.notice = null }
    }
    LaunchedEffect(fullscreen, vm.floating) { onFullscreen(fullscreen && !vm.floating) }
    LaunchedEffect(vm.scanned) { if (vm.scanned != null) { vm.leave(); addingTv = true } }
    LaunchedEffect(vm.current, vm.unlocked) { if (vm.current == null || !vm.unlocked) fullscreen = false }
    DisposableEffect(vm.current != null) {
        if (vm.current != null) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // With the lock on, keep the TV's picture out of the recent-apps preview too.
    LaunchedEffect(vm.appLock) {
        if (vm.appLock) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    CompositionLocalProvider(LocalContentColor provides Tone.Text) {
        Box(Modifier.fillMaxSize().background(Tone.Room)) {
            Crossfade(vm.unlocked, animationSpec = tween(350), label = "lock") { unlocked ->
                if (!unlocked) Locked(onUnlock)
                else SharedTransitionLayout {
                    val screen = vm.current ?: if (addingTv || vm.tvs.isEmpty()) Setup else Home
                    AnimatedContent(
                        screen, contentKey = { (it as? com.controltv.remote.data.Tv)?.id ?: it },
                        transitionSpec = { fadeIn(tween(320, 90)) togetherWith fadeOut(tween(200)) }, label = "screen",
                    ) { target ->
                        when (target) {
                            Home -> HomeScreen(vm, this@SharedTransitionLayout, this, { addingTv = true }, onLockChange)
                            Setup -> {
                                BackHandler(vm.tvs.isNotEmpty()) { addingTv = false; vm.scanned = null }
                                SetupScreen(vm, this@SharedTransitionLayout, this, canClose = vm.tvs.isNotEmpty(), onClose = { addingTv = false; vm.scanned = null })
                            }
                            is com.controltv.remote.data.Tv -> {
                                BackHandler { if (fullscreen) fullscreen = false else vm.leave() }
                                val pace = remember { if (vm.justJoined) 110f else 320f }
                                val frame = Modifier.sharedBounds(
                                    rememberSharedContentState("tv-${target.id}"), this,
                                    boundsTransform = { _, _ -> spring(0.82f, pace) },
                                )
                                RemoteScreen(vm, target, frame, fullscreen) { fullscreen = it }
                            }
                        }
                    }
                }
            }
            if (!vm.floating) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(8.dp))
        }
    }
}

private data object Home
private data object Setup

@Composable
private fun Locked(onUnlock: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(40.dp), tint = Tone.Lamp)
    Text("Control TV is locked", style = MaterialTheme.typography.headlineMedium)
    PrimaryButton("Unlock", onClick = onUnlock)
}
