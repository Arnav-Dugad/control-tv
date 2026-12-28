package com.controltv.remote

import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.graphics.Color
import android.os.Bundle
import android.os.CancellationSignal
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.controltv.remote.data.Sound
import com.controltv.remote.tv.TvActivity
import com.controltv.remote.tv.TvService
import com.controltv.remote.ui.ControlTvApp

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
        setContent { ControlTvApp(vm, onUnlock = ::unlock, onFullscreen = ::setFullscreen, onLockChange = ::changeLock) }
    }

    override fun onStart() {
        super.onStart()
        if (vm.unlocked) vm.connect() else unlock()
        Updater.onShown(this)
    }

    /** Never keep controlling or streaming the TV from the background. */
    override fun onStop() {
        super.onStop()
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
        vm.connect()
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
                    vm.notice = message.toString()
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
