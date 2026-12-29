package com.controltv.remote.ui

import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * The remote's sense of touch. Each kind of action feels different, so the hand knows what happened without looking.
 * Follows the phone's own setting for touch vibration.
 */
class Haptics(private val view: View) {
    private val vibrator = view.context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)

    /** Moving one step. */
    fun tick() = play(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f) { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    /** Any ordinary key. */
    fun press() = play(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.5f) { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_PRESS) }

    /** Choosing something: OK, a button that does something. */
    fun firm() = play(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f) { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }

    /** Nothing further in that direction. */
    fun thud() = play(VibrationEffect.Composition.PRIMITIVE_THUD, 0.5f) {
        if (vibrator.hasAmplitudeControl()) vibrator.vibrate(VibrationEffect.createOneShot(26, 80), touch)
        else view.performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE)
    }

    fun hold() { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    fun done() { view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }

    /** Something charging up, from a whisper at 0 to a clear pulse at 1. */
    fun rise(progress: Float) = play(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.15f + 0.85f * progress) { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    private inline fun play(primitive: Int, strength: Float, otherwise: () -> Unit) {
        if (vibrator.areAllPrimitivesSupported(primitive)) vibrator.vibrate(VibrationEffect.startComposition().addPrimitive(primitive, strength).compose(), touch)
        else otherwise()
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
