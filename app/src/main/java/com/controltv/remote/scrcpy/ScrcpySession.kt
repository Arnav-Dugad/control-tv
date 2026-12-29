package com.controltv.remote.scrcpy

import android.util.Log
import com.controltv.remote.data.Quality
import com.controltv.remote.data.Sound
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.shell.AdbShellPacket
import com.flyfishxu.kadb.shell.AdbShellStream
import com.flyfishxu.kadb.stream.AdbStream
import kotlinx.coroutines.CompletableDeferred
import okio.source
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.random.Random

/** One running scrcpy server on the TV. All constructor-time work blocks; call [start] off the main thread. */
class ScrcpySession private constructor(
    private val shell: AdbShellStream,
    private val renderer: VideoRenderer,
    val config: Config,
    private val events: Events,
) : AutoCloseable {
    interface Events {
        fun onVideoSize(width: Int, height: Int)
        fun onFrame(session: ScrcpySession, ptsUs: Long)
        fun onNotice(message: String)
    }

    data class Config(val mirror: Boolean, val quality: Quality, val sound: Sound, val display: Int = 0)

    /** Completes with the reason once the session is over. */
    val ended = CompletableDeferred<Throwable>()

    /** Completes when this session's picture has taken over the screen. */
    val live = CompletableDeferred<Unit>()

    /** Stops taking in video, which leaves the network to a session that is about to replace this one. */
    @Volatile var videoPaused = false

    private val closed = AtomicBoolean(false)
    private val streams = mutableListOf<AdbStream>()
    private val outgoing = LinkedBlockingQueue<ControlMessage>()
    @Volatile private var lastLog = ""
    @Volatile private var notInstalled = false

    fun send(message: ControlMessage) {
        if (!closed.get()) outgoing.put(message)
    }

    private fun open(kadb: Kadb, scid: Int, config: Config) {
        val socket = "localabstract:scrcpy_%08x".format(scid)
        val first = openFirst(kadb, socket)
        val video = if (config.mirror) first else null
        val audio = if (config.sound != Sound.OFF) nextStream(kadb, socket, first, config.mirror) else null
        val control = nextStream(kadb, socket, first, video != null || audio != null)

        if (video != null) worker("video") { readVideo(video) }
        if (audio != null) worker("audio", fatal = false) { readAudio(audio) }
        worker("control") { writeControl(control) }
    }

    /** The server needs a moment to start listening; it sends one byte when the first socket connects. */
    private fun openFirst(kadb: Kadb, socket: String): AdbStream {
        repeat(CONNECT_ATTEMPTS) {
            if (closed.get() || ended.isCompleted) throw IOException(serverError())
            val stream = try {
                kadb.open(socket)
            } catch (e: IOException) {
                if (!kadb.connectionCheck()) throw e
                Thread.sleep(100)
                return@repeat
            }
            track(stream)
            stream.source.readByte()
            return stream
        }
        throw IOException(serverError())
    }

    private fun nextStream(kadb: Kadb, socket: String, first: AdbStream, firstTaken: Boolean): AdbStream =
        if (firstTaken) kadb.open(socket).also(::track) else first

    private fun track(stream: AdbStream) = synchronized(streams) { streams += stream }

    private fun serverError() = "The TV could not start remote control. $lastLog".trim()

    private fun readVideo(stream: AdbStream) {
        val source = stream.source
        val codec = source.readInt()
        if (codec != CODEC_H264) throw IOException("The TV could not start screen mirroring. $lastLog")
        // Hold back until the first picture is here in full, so a session that replaces another does so without a gap.
        var size: StreamPacket.Session? = null
        val waiting = ArrayList<StreamPacket.Media>()
        while (true) {
            while (videoPaused && !closed.get()) Thread.sleep(20)
            when (val packet = StreamPacket.read(source)) {
                is StreamPacket.Session -> { size = packet; waiting.clear() }
                is StreamPacket.Media -> {
                    val start = size
                    if (start == null) renderer.onMedia(this, packet)
                    else {
                        waiting += packet
                        if (packet.isConfig) continue
                        size = null
                        if (closed.get()) return
                        renderer.show(this, start)
                        events.onVideoSize(start.width, start.height)
                        waiting.forEach { renderer.onMedia(this, it) }
                        waiting.clear()
                        live.complete(Unit)
                    }
                    if (!packet.isConfig) events.onFrame(this, packet.ptsUs)
                }
            }
        }
    }

    private fun readAudio(stream: AdbStream) {
        val source = stream.source
        if (source.readInt() != CODEC_OPUS) {
            events.onNotice("This TV did not allow its sound to be captured")
            return
        }
        AudioPlayer().use { player ->
            while (!closed.get()) (StreamPacket.read(source) as? StreamPacket.Media)?.let(player::onMedia)
        }
    }

    private fun writeControl(stream: AdbStream) {
        val batch = ArrayList<ControlMessage>()
        while (!closed.get()) {
            batch.clear()
            batch += outgoing.take()
            outgoing.drainTo(batch)
            ControlMessage.coalesce(batch).forEach { stream.sink.write(it.bytes) }
            stream.sink.flush()
        }
    }

    private fun readLog() {
        while (true) {
            when (val packet = shell.read()) {
                is AdbShellPacket.Exit -> throw IOException("Remote control stopped on the TV. $lastLog".trim())
                else -> packet.payload.decodeToString().lines().filter { it.isNotBlank() }.forEach {
                    if (it.trim() == NOT_INSTALLED) { notInstalled = true; throw IOException("Not installed yet") }
                    Log.i(TAG, "TV: $it")
                    if ("ERROR" in it || "Exception" in it) lastLog = it.trim().take(200)
                }
            }
        }
    }

    private fun worker(name: String, fatal: Boolean = true, block: () -> Unit) {
        thread(name = "tv-$name", isDaemon = true) {
            try {
                block()
            } catch (e: Exception) {
                if (!closed.get()) Log.w(TAG, "$name stopped", e)
                if (fatal) ended.complete(e)
                else if (!closed.get()) events.onNotice("Sound stopped: ${e.message}")
            }
        }
    }

    /** Touches the network, so call off the main thread. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        ended.complete(IOException("Closed"))
        outgoing.put(ControlMessage.resetVideo()) // wakes the writer so it can exit
        renderer.release(this)
        synchronized(streams) { streams.toList() }.forEach { runCatching { it.close() } }
        runCatching { shell.close() }
    }

    companion object {
        private const val TAG = "ScrcpySession"
        const val SERVER_VERSION = "5.2"
        const val SERVER_SHA256 = "24c077cb675b72adfa759e9d46a561585201a999fba172e196de85c71aae7e56"
        const val SERVER_ASSET = "scrcpy-server.bin"
        private const val REMOTE_PATH = "/data/local/tmp/control-tv-server.jar"
        /** adb leaves pushed files writable by everyone, so close that before trusting the hash. */
        private const val REMOTE_HASH = "chmod 400 $REMOTE_PATH && sha256sum $REMOTE_PATH"
        private const val HASH_MATCHES = "[ \"\$($REMOTE_HASH | cut -c1-64)\" = $SERVER_SHA256 ]"
        private const val NOT_INSTALLED = "control-tv-not-installed"
        private const val CODEC_H264 = 0x68323634
        private const val CODEC_OPUS = 0x6F707573
        private const val CONNECT_ATTEMPTS = 100
        private const val MODE_0600 = 384

        fun start(
            kadb: Kadb,
            server: () -> InputStream,
            config: Config,
            renderer: VideoRenderer,
            events: Events,
        ): ScrcpySession {
            repeat(2) { attempt ->
                val scid = Random.nextInt(0, Int.MAX_VALUE)
                // Checked and started in one go, which saves a slow link two round trips.
                val shell = kadb.openShell("$HASH_MATCHES && ${command(arguments(scid, config))}; echo $NOT_INSTALLED")
                val session = ScrcpySession(shell, renderer, config, events)
                try {
                    session.worker("log") { session.readLog() }
                    session.open(kadb, scid, config)
                    return session
                } catch (e: Throwable) {
                    session.close()
                    if (!session.notInstalled || attempt > 0) throw e
                    installServer(kadb, server)
                }
            }
            throw IOException("The helper file on the TV failed its security check")
        }

        /** Round trip in ms: the TV answers a request for a socket that does not exist straight away. */
        fun ping(kadb: Kadb): Int? {
            val start = System.nanoTime()
            try {
                kadb.open("localabstract:control_tv_ping").close()
            } catch (_: IOException) {
                if (!kadb.connectionCheck()) return null
            }
            return ((System.nanoTime() - start) / 1_000_000).toInt()
        }

        fun listApps(kadb: Kadb, server: () -> InputStream): List<TvApp> {
            installServer(kadb, server)
            return TvApp.parse(kadb.shell(command(listOf("list_apps=true", "cleanup=false"))).output)
        }

        internal fun arguments(scid: Int, config: Config) = buildList {
            add("scid=%08x".format(scid))
            add("log_level=info")
            add("tunnel_forward=true")
            add("send_device_meta=false")
            add("cleanup=false")
            add("clipboard_autosync=false")
            add("power_on=false")
            if (config.display != 0) add("display_id=${config.display}")
            add("video=${config.mirror}")
            if (config.mirror) {
                add("video_codec=h264")
                add("max_size=${config.quality.maxSize}")
                add("video_bit_rate=${config.quality.bitRate}")
                add("max_fps=${config.quality.fps}")
            }
            add("audio=${config.sound != Sound.OFF}")
            if (config.sound != Sound.OFF) add("audio_codec=opus")
            if (config.sound == Sound.PHONE) add("audio_source=output")
            if (config.sound == Sound.BOTH) { add("audio_source=playback"); add("audio_dup=true") }
        }

        private fun command(args: List<String>) =
            "CLASSPATH=$REMOTE_PATH exec app_process / com.genymobile.scrcpy.Server $SERVER_VERSION ${args.joinToString(" ")}"

        /** Runs only the exact server build this app ships, re-sending it if the TV's copy differs. */
        private fun installServer(kadb: Kadb, server: () -> InputStream) {
            if (remoteHash(kadb) == SERVER_SHA256) return
            server().source().use { kadb.push(it, REMOTE_PATH, MODE_0600, System.currentTimeMillis()) }
            if (remoteHash(kadb) != SERVER_SHA256) throw IOException("The helper file on the TV failed its security check")
        }

        private fun remoteHash(kadb: Kadb) = kadb.shell(REMOTE_HASH).output.substringBefore(' ').trim()
    }
}
