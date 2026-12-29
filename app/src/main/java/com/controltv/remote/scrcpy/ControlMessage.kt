package com.controltv.remote.scrcpy

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Client-to-TV messages, in the wire format of scrcpy server 5.2 (ControlMessageReader). */
class ControlMessage private constructor(val bytes: ByteArray, val isMove: Boolean = false) {
    companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val MAX_INJECT_TEXT = 300

        private inline fun build(size: Int, isMove: Boolean = false, fill: ByteBuffer.() -> Unit) =
            ControlMessage(ByteBuffer.allocate(size).apply(fill).array(), isMove)

        fun key(action: Int, keyCode: Int, repeat: Int = 0) = build(14) {
            put(0); put(action.toByte()); putInt(keyCode); putInt(repeat); putInt(0)
        }

        fun touch(action: Int, x: Int, y: Int, width: Int, height: Int) = build(32, action == ACTION_MOVE) {
            put(2); put(action.toByte()); putLong(POINTER_FINGER)
            putInt(x); putInt(y); putShort(width.toShort()); putShort(height.toShort())
            putShort(if (action == ACTION_UP) 0 else 0xFFFF.toShort())
            putInt(0); putInt(0)
        }

        /** Plain ASCII is typed as keys; anything else goes through the TV's clipboard. */
        fun text(text: String): List<ControlMessage> =
            if (text.all { it.code in 32..126 }) text.chunked(MAX_INJECT_TEXT).map { injectText(it) }
            else listOf(paste(text))

        private fun injectText(text: String): ControlMessage {
            val data = text.toByteArray()
            return build(5 + data.size) { put(1); putInt(data.size); put(data) }
        }

        private fun paste(text: String): ControlMessage {
            val data = text.toByteArray()
            return build(14 + data.size) { put(9); putLong(0); put(1); putInt(data.size); put(data) }
        }

        fun startApp(packageName: String): ControlMessage {
            val data = packageName.toByteArray()
            require(data.size <= 255)
            return build(2 + data.size) { put(16); put(data.size.toByte()); put(data) }
        }

        fun resetVideo() = build(1) { put(17) }

        /** Plugs a mouse into the TV, as far as the TV can tell, so that it shows its own pointer. */
        fun plugMouse(): ControlMessage {
            val name = "Control TV pointer".toByteArray()
            return build(10 + name.size + MOUSE.size) {
                put(12); putShort(MOUSE_ID); putShort(0); putShort(0)
                put(name.size.toByte()); put(name); putShort(MOUSE.size.toShort()); put(MOUSE)
            }
        }

        /** One report from that mouse. [wheel] is in notches, up being positive. */
        fun mouse(dx: Int, dy: Int, pressed: Boolean, wheel: Int = 0) = build(11) {
            put(13); putShort(MOUSE_ID); putShort(6)
            order(ByteOrder.LITTLE_ENDIAN)
            put(if (pressed) 1 else 0); putShort(dx.coerceIn(-32767, 32767).toShort()); putShort(dy.coerceIn(-32767, 32767).toShort())
            put(wheel.coerceIn(-127, 127).toByte())
        }

        fun unplugMouse() = build(3) { put(14); putShort(MOUSE_ID) }

        private const val MOUSE_ID: Short = 2

        /** What the mouse says about itself (USB HID): one button, two 16-bit movements and a wheel. */
        private val MOUSE = intArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x09, 0x01, 0xA1, 0x00, // a mouse, with a pointer:
            0x05, 0x09, 0x19, 0x01, 0x29, 0x01, 0x15, 0x00, 0x25, 0x01, 0x95, 0x01, 0x75, 0x01, 0x81, 0x02, // one button, one bit
            0x95, 0x01, 0x75, 0x07, 0x81, 0x03, // seven unused bits
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x16, 0x01, 0x80, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x02, 0x81, 0x06, // x and y
            0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x01, 0x81, 0x06, // wheel
            0xC0, 0xC0,
        ).map { it.toByte() }.toByteArray()

        private const val POINTER_FINGER = -2L

        /** Drops finger positions that a newer one already replaces, so slow links don't lag behind. */
        fun coalesce(messages: List<ControlMessage>): List<ControlMessage> =
            messages.filterIndexed { i, m -> !(m.isMove && messages.getOrNull(i + 1)?.isMove == true) }
    }
}
