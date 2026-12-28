package com.controltv.remote.scrcpy

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Plays the TV's Opus sound. Audio that arrives too late is dropped rather than building up delay. */
class AudioPlayer : AutoCloseable {
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()
    private val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
        )
        .setAudioFormat(
            AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        )
        .setBufferSizeInBytes(RATE * 4 * BUFFER_MS / 1000)
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .build()

    fun onMedia(packet: StreamPacket.Media) {
        if (packet.isConfig) {
            start(packet.data)
            return
        }
        val c = codec ?: return
        val index = c.dequeueInputBuffer(10_000)
        if (index >= 0) {
            c.getInputBuffer(index)!!.apply { clear(); put(packet.data) }
            c.queueInputBuffer(index, 0, packet.data.size, packet.ptsUs, 0)
        }
        while (true) {
            val out = c.dequeueOutputBuffer(info, 0)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (out < 0) break
            c.getOutputBuffer(out)?.let { track.write(it, info.size, AudioTrack.WRITE_NON_BLOCKING) }
            c.releaseOutputBuffer(out, false)
        }
    }

    private fun start(opusHead: ByteArray) {
        codec?.release()
        val preSkip = ByteBuffer.wrap(opusHead).order(ByteOrder.LITTLE_ENDIAN).getShort(10).toInt() and 0xFFFF
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, 2).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(opusHead))
            setByteBuffer("csd-1", nanos(preSkip * 1_000_000_000L / RATE))
            setByteBuffer("csd-2", nanos(80_000_000L))
        }
        codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
            configure(format, null, null, 0)
            start()
        }
        track.play()
    }

    private fun nanos(value: Long): ByteBuffer =
        ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).apply { flip() }

    override fun close() {
        codec?.release()
        codec = null
        track.release()
    }

    private companion object {
        const val RATE = 48_000
        const val BUFFER_MS = 160
    }
}
