package com.controltv.remote

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.CancellationSignal
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.snapshotFlow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.controltv.remote.data.Sound
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.tv.TvActivity
import com.controltv.remote.tv.TvService
import com.controltv.remote.ui.ControlTvApp
import kotlinx.coroutines.launch

private const val FLOATING_KEY = "com.controltv.remote.FLOATING_KEY"

class MainActivity : ComponentActivity() {
    private val vm: TvViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A TV's app list opens TvActivity, but its installer's Open button and file managers start this one.
        if (TvService.isTv(this)) {
            startActivity(Intent(this, TvActivity::class.java))
            finish()
            return
        }
        val clear = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        window.isNavigationBarContrastEnforced = false
        openCode(intent)
        lifecycleScope.launch { snapshotFlow { floatingScreen() }.collect(::setPictureInPictureParams) }
        registerReceiver(floatingKeys, IntentFilter(FLOATING_KEY), RECEIVER_NOT_EXPORTED)
        setContent { ControlTvApp(vm, onUnlock = ::unlock, onFullscreen = ::setFullscreen, onLockChange = ::changeLock) }
    }

    /** The code on a TV, read by the phone's own camera app. */
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openCode(intent) }
    private fun openCode(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        PhoneLink.idFromCode(intent.dataString.orEmpty())?.let { vm.scanned = it } ?: run { vm.notice = "That code is not from Control TV" }
        intent.action = null // once is enough, also when Android recreates this screen
    }

    /** While a picture is showing, leaving the app turns it into a small screen on top, with its most useful keys. */
    private fun floatingScreen(): PictureInPictureParams {
        val (w, h) = vm.videoSize
        val on = vm.floatWhenLeaving && vm.hasPicture && vm.current != null && vm.unlocked
        val paused = vm.playing?.playing == false
        return PictureInPictureParams.Builder()
            .setAutoEnterEnabled(on)
            .setSeamlessResizeEnabled(true)
            .setAspectRatio(Rational(w, h).let { if (it.toFloat() in 0.42f..2.39f) it else Rational(16, 9) })
            .setActions(listOf(
                floatingKey(R.drawable.ic_back, "Back", KeyEvent.KEYCODE_BACK),
                floatingKey(if (paused) R.drawable.ic_play else if (vm.playing != null) R.drawable.ic_pause else R.drawable.ic_play_pause, "Play or pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                floatingKey(R.drawable.ic_home, "Home", KeyEvent.KEYCODE_HOME),
            ))
            .build()
    }

    private fun floatingKey(icon: Int, label: String, code: Int) = RemoteAction(
        Icon.createWithResource(this, icon), label, label,
        PendingIntent.getBroadcast(this, code, Intent(FLOATING_KEY).setPackage(packageName).putExtra("key", code), PendingIntent.FLAG_IMMUTABLE),
    )

    private val floatingKeys = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.press(intent.getIntExtra("key", 0))
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        vm.floating = isInPictureInPictureMode
        // Growing back to the whole app counts as opening it. When it was closed instead, onStop does the rest.
        if (!isInPictureInPictureMode && vm.appLock && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            vm.disconnect()
            vm.unlocked = false
            unlockOnFocus = true
        }
    }

    /** Android cancels a question asked while the window is still growing, so it waits until the window has settled. */
    private var unlockOnFocus = false
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && unlockOnFocus) { unlockOnFocus = false; if (!vm.unlocked) unlock() }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(floatingKeys) } // on a TV it was never registered
    }

    override fun onStart() {
        super.onStart()
        if (vm.unlocked) vm.onShown() else unlock()
        Updater.onShown(this)
    }

    /** Never keep controlling or streaming the TV from the background. */
    override fun onStop() {
        super.onStop()
        unlockOnFocus = false // onStart asks
        if (isChangingConfigurations) return
        vm.disconnect()
        if (vm.appLock) vm.unlocked = false
        Updater.onHidden(this, idle = vm.tvs.isNotEmpty())
    }

    /** The phone's volume buttons act on the TV, unless the TV's sound is playing on this phone. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent) = sendVolume(event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent) = sendVolume(event) || super.onKeyUp(keyCode, event)

    private fun sendVolume(event: KeyEvent): Boolean {
        val volume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!volume || vm.link !is Link.On || vm.sound != Sound.OFF) return false
        vm.key(event.action, event.keyCode, event.repeatCount)
        return true
    }

    private fun unlock() = authenticate("Unlock Control TV") {
        vm.unlocked = true
        vm.onShown()
    }

    /** Requires a successful check both ways, so nobody can turn the lock off, or on without a way in. */
    private fun changeLock(enabled: Boolean) = authenticate("Confirm it's you") { vm.changeAppLock(enabled) }

    private fun authenticate(title: String, onSuccess: () -> Unit) {
        BiometricPrompt.Builder(this)
            .setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    val cancelled = code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                    if (!cancelled) vm.notice = message.toString() // the locked screen itself offers to try again
                }
            })
    }

    private fun setFullscreen(full: Boolean) {
        requestedOrientation =
            if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (full) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
