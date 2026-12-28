package com.controltv.remote.scrcpy

import java.nio.ByteBuffer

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

        private const val POINTER_FINGER = -2L

        /** Drops finger positions that a newer one already replaces, so slow links don't lag behind. */
        fun coalesce(messages: List<ControlMessage>): List<ControlMessage> =
            messages.filterIndexed { i, m -> !(m.isMove && messages.getOrNull(i + 1)?.isMove == true) }
    }
}
