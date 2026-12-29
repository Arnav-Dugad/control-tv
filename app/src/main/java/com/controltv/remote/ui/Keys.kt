package com.controltv.remote.ui

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.GridKey
import com.controltv.remote.data.PadMode

/** How a key looks, and the TV key it stands for if it is one. */
class KeyLook(@DrawableRes val icon: Int, val caption: String, val label: String = caption, val code: Int? = null, val tint: Color = Tone.Text)

fun GridKey.look(vm: TvViewModel): KeyLook = when (this) {
    GridKey.BACK -> KeyLook(R.drawable.ic_back, "Back", code = KeyEvent.KEYCODE_BACK)
    GridKey.HOME -> KeyLook(R.drawable.ic_home, "Home", code = KeyEvent.KEYCODE_HOME)
    GridKey.VOICE -> KeyLook(R.drawable.ic_mic, "Speak", "Speak to type", tint = Tone.Light)
    GridKey.TYPE -> KeyLook(R.drawable.ic_keyboard, "Type")
    GridKey.APPS -> KeyLook(R.drawable.ic_apps, "Apps")
    GridKey.TOUCH -> when (vm.padMode) {
        PadMode.BUTTONS -> KeyLook(R.drawable.ic_dpad, "Buttons", "Pad: buttons. Change to swiping")
        PadMode.SWIPE -> KeyLook(R.drawable.ic_swipe, "Swipe", "Pad: swiping. Change to the pointer")
        PadMode.POINTER -> KeyLook(R.drawable.ic_pointer, "Pointer", "Pad: pointer. Change to buttons")
    }
    GridKey.EXPAND -> KeyLook(R.drawable.ic_fullscreen, "Expand", "Full screen")
    GridKey.MORE -> KeyLook(R.drawable.ic_more, "More", "All controls")
    GridKey.MENU -> KeyLook(R.drawable.ic_menu, "TV menu", code = KeyEvent.KEYCODE_MENU)
    GridKey.INPUTS -> KeyLook(R.drawable.ic_input, "Inputs")
    GridKey.SLEEP -> KeyLook(R.drawable.ic_timer, "Sleep", "Sleep timer", tint = if (vm.sleepTimer != null) Tone.Candle else Tone.Text)
    GridKey.PHOTO -> KeyLook(R.drawable.ic_camera, "Photo", "Save a photo of the picture")
    GridKey.CARE -> KeyLook(R.drawable.ic_care, "TV care")
    GridKey.MUTE -> KeyLook(R.drawable.ic_mute, "Mute", code = KeyEvent.KEYCODE_VOLUME_MUTE, tint = if (vm.volume?.muted == true) Tone.Candle else Tone.Text)
    GridKey.PLAY -> KeyLook(R.drawable.ic_play_pause, "Play", "Play or pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    GridKey.REWIND -> KeyLook(R.drawable.ic_rewind, "Rewind", code = KeyEvent.KEYCODE_MEDIA_REWIND)
    GridKey.FORWARD -> KeyLook(R.drawable.ic_forward, "Forward", "Fast forward", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
    GridKey.OPTIONS -> KeyLook(R.drawable.ic_tune, "Picture", "Picture and sound")
}

private val KeyShape = RoundedCornerShape(22.dp)

/** Keys in rows of four. [onKey] handles those that open something on the phone; the others go straight to the TV. */
@Composable
fun KeyGrid(vm: TvViewModel, keys: List<GridKey>, height: Dp = 64.dp, onKey: (GridKey) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    keys.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            row.forEach { key ->
                val look = key.look(vm)
                val place = Modifier.weight(1f).height(height)
                if (look.code != null) KeyButton(vm, look.icon, look.label, look.code, place, KeyShape, tint = look.tint, caption = look.caption)
                else Box(
                    place.pressable(shape = KeyShape, fill = Tone.Glass) { onKey(key) }.semantics(mergeDescendants = true) { contentDescription = look.label },
                    Alignment.Center,
                ) { Captioned(look.icon, look.caption, look.tint) }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
