package com.controltv.remote.scrcpy

import okio.BufferedSource
import java.io.IOException

sealed interface StreamPacket {
    data class Session(val width: Int, val height: Int) : StreamPacket
    class Media(val data: ByteArray, val ptsUs: Long, val isConfig: Boolean, val isKey: Boolean) : StreamPacket

    companion object {
        private const val MAX_PACKET = 16 * 1024 * 1024

        fun read(source: BufferedSource): StreamPacket {
            val head = source.readLong()
            val tail = source.readInt()
            if (head < 0) { // top bit set: session packet, laid out as flags(4) width(4) height(4)
                val width = head.toInt()
                if (width !in 1..16384 || tail !in 1..16384) throw IOException("Bad video size ${width}x$tail")
                return Session(width, tail)
            }
            if (tail !in 1..MAX_PACKET) throw IOException("Bad packet size $tail")
            return Media(
                data = source.readByteArray(tail.toLong()),
                ptsUs = head and (1L shl 61) - 1,
                isConfig = head and (1L shl 62) != 0L,
                isKey = head and (1L shl 61) != 0L,
            )
        }
    }
}
