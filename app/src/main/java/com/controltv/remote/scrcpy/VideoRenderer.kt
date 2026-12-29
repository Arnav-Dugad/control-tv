package com.controltv.remote.scrcpy

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import kotlin.concurrent.thread

/**
 * Decodes the TV's H.264 stream onto a surface. The surface can come and go at any time; whenever a
 * new one appears, the TV is asked to restart the stream so the picture returns at once.
 */
class VideoRenderer(private val onFirstFrame: () -> Unit) {
    private class Decoder(val codec: MediaCodec, val output: Thread, @Volatile var running: Boolean = true)

    private val lock = Any()
    private var surface: Surface? = null
    private var decoder: Decoder? = null
    @Volatile private var source: ScrcpySession? = null
    private var width = 0
    private var height = 0

    fun attach(value: Surface) {
        synchronized(lock) {
            releaseDecoder()
            surface = value
        }
        requestKeyFrame()
    }

    /** Must not return until the decoder has let go of the surface, which is about to be destroyed. */
    fun detach(value: Surface) = synchronized(lock) {
        if (surface === value) {
            releaseDecoder()
            surface = null
        }
    }

    private fun requestKeyFrame() { source?.send(ControlMessage.resetVideo()) }

    /** From here on, shows [from] and ignores whichever session it replaces. The last picture stays until its first one. */
    fun show(from: ScrcpySession, session: StreamPacket.Session) = synchronized(lock) {
        releaseDecoder()
        source = from
        width = session.width
        height = session.height
    }

    fun onMedia(from: ScrcpySession, packet: StreamPacket.Media) {
        val failed = synchronized(lock) {
            if (from !== source) return
            val target = surface?.takeIf { it.isValid } ?: return
            if (packet.isConfig) releaseDecoder()
            if (decoder == null && !packet.isConfig) return
            try {
                val active = decoder ?: startDecoder(target).also { decoder = it }
                !feed(active.codec, packet)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Decoder failed, restarting", e)
                true
            }.also { if (it) releaseDecoder() }
        }
        if (failed) requestKeyFrame()
    }

    fun release(from: ScrcpySession) = synchronized(lock) {
        if (from === source) {
            releaseDecoder()
            source = null
        }
    }

    private fun feed(codec: MediaCodec, packet: StreamPacket.Media): Boolean {
        val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
        if (index < 0) return false
        val buffer = codec.getInputBuffer(index) ?: return false
        if (buffer.capacity() < packet.data.size) return false
        buffer.clear()
        buffer.put(packet.data)
        val flags = if (packet.isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
        codec.queueInputBuffer(index, 0, packet.data.size, packet.ptsUs, flags)
        return true
    }

    private fun startDecoder(target: Surface): Decoder {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(width * height, 1 shl 20))
        }
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            codec.configure(format, target, null, 0)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw IllegalStateException("Cannot start video decoder", e)
        }
        lateinit var created: Decoder
        val output = thread(start = false, name = "video-output") {
            val info = MediaCodec.BufferInfo()
            var shown = false
            try {
                while (created.running) {
                    val index = codec.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                    if (index >= 0) {
                        codec.releaseOutputBuffer(index, true)
                        if (!shown) { shown = true; onFirstFrame() }
                    }
                }
            } catch (e: IllegalStateException) {
                if (created.running) Log.w(TAG, "Video output stopped", e)
            }
        }
        created = Decoder(codec, output)
        output.start()
        return created
    }

    private fun releaseDecoder() {
        val old = decoder ?: return
        decoder = null
        old.running = false
        old.output.join(500)
        runCatching { old.codec.stop() }
        old.codec.release()
    }

    private companion object {
        const val TAG = "VideoRenderer"
        const val INPUT_TIMEOUT_US = 500_000L
        const val OUTPUT_TIMEOUT_US = 20_000L
    }
}
