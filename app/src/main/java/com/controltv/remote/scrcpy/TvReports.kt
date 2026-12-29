package com.controltv.remote.scrcpy

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.shell.AdbShellPacket
import com.flyfishxu.kadb.shell.AdbShellStream
import org.json.JSONObject
import java.io.Closeable

data class Volume(val level: Int, val max: Int, val muted: Boolean) {
    val fraction get() = if (muted || max <= 0) 0f else level.toFloat() / max
}

data class NowPlaying(
    val packageName: String, val app: String, val title: String, val by: String, val playing: Boolean, val skips: Boolean, val seeks: Boolean,
    val duration: Long, val art: Bitmap?, private val position: Long, private val speed: Float, private val at: Long,
) {
    /** Where playback is at this moment, counted on from the last report. */
    fun positionAt(now: Long): Long = (position + if (playing) ((now - at) * speed).toLong() else 0).let { if (duration > 0) it.coerceAtMost(duration) else it }

    /** As it will be once the TV has jumped there. */
    fun movedTo(ms: Long, now: Long) = copy(position = ms, at = now)

    companion object {
        fun from(json: JSONObject, before: NowPlaying?, now: Long): NowPlaying {
            val art = if (json.optBoolean("newArt")) json.optString("art").takeIf { it.isNotEmpty() }?.let(TvReports::picture) else before?.art
            return NowPlaying(
                json.getString("pkg"), json.optString("app"), json.optString("title"), json.optString("by"), json.optBoolean("on"), json.optBoolean("skips"), json.optBoolean("seeks"),
                json.optLong("duration"), art, json.optLong("position"), json.optDouble("speed", 1.0).toFloat(), now,
            )
        }
    }
}

/** One of the TV's sockets, under the name its owner gave it. */
data class TvInput(val id: String, val name: String, val connected: Boolean)

/** An app's own artwork. [wide] pictures fill the tile; others are icons that sit on it. */
class AppPicture(val bitmap: Bitmap, val wide: Boolean)

/** The phone's side of [com.controltv.remote.tv.Reporter]. Does nothing on a TV without a recent Control TV app. */
class TvReports private constructor(private val shell: AdbShellStream) : Closeable {
    /** Blocks until the link or the TV's helper ends. */
    fun watch(onVolume: (Volume) -> Unit, onPlaying: (NowPlaying?) -> Unit, onAwake: (Boolean) -> Unit, onFront: (String) -> Unit) {
        var playing: NowPlaying? = null
        lines(shell) { line ->
            val json = JSONObject(line)
            json.optJSONArray("volume")?.let { onVolume(Volume(it.getInt(0), it.getInt(1), it.getBoolean(2))) }
            if (json.has("awake")) onAwake(json.getBoolean("awake"))
            if (json.has("front")) onFront(json.getString("front"))
            if (json.has("playing")) {
                playing = json.optJSONObject("playing")?.let { NowPlaying.from(it, playing, SystemClock.elapsedRealtime()) }
                onPlaying(playing)
            }
        }
    }

    /** Jumps to a moment in what [packageName] is playing. */
    fun seek(packageName: String, ms: Long) { if (PACKAGE.matches(packageName)) shell.write("seek $packageName $ms\n") }

    override fun close() = shell.close()

    companion object {
        private const val APP = "com.controltv.remote"
        /** The first TV app that brings the reporter. */
        private const val FIRST_VERSION = 9
        /** The first whose reporter can list the TV's inputs. */
        private const val INPUTS_VERSION = 10
        private const val MAX_LINE = 1 shl 20
        private val PACKAGE = Regex("""[A-Za-z][\w.]*""")

        fun open(kadb: Kadb) = TvReports(kadb.openShell(command("watch")))

        /** Sends each app's picture as it arrives. */
        fun pictures(kadb: Kadb, packages: List<String>, onPicture: (String, AppPicture) -> Unit) {
            val asked = packages.filter(PACKAGE::matches).toSet()
            if (asked.isEmpty()) return
            kadb.openShell(command("pictures ${asked.joinToString(" ")}")).use { shell ->
                lines(shell) { line ->
                    val json = JSONObject(line)
                    val name = json.getString("pkg")
                    if (name in asked) picture(json.getString("image"))?.let { onPicture(name, AppPicture(it, json.getBoolean("wide"))) }
                }
            }
        }

        /** The TV's HDMI sockets and the like. Empty on a TV that does not say. */
        fun inputs(kadb: Kadb): List<TvInput> {
            val found = mutableListOf<TvInput>()
            kadb.openShell(command("inputs", INPUTS_VERSION)).use { shell ->
                lines(shell) { val json = JSONObject(it); found += TvInput(json.getString("id"), json.getString("name"), json.getBoolean("connected")) }
            }
            return found
        }

        internal fun picture(text: String): Bitmap? = runCatching {
            val bytes = Base64.decode(text, Base64.DEFAULT)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
            if (size.outWidth !in 1..1024 || size.outHeight !in 1..1024) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()

        private fun command(args: String, since: Int = FIRST_VERSION) =
            "v=\$(pm list packages --show-versioncode $APP | grep -m1 '$APP '); [ \"\${v##*:}\" -ge $since ] 2>/dev/null || exit 0; " +
                "p=\$(pm path $APP | grep -m1 base.apk); CLASSPATH=\${p#package:} exec app_process / com.controltv.remote.tv.Reporter $args"

        private fun lines(shell: AdbShellStream, onLine: (String) -> Unit) {
            val pending = java.io.ByteArrayOutputStream()
            while (true) {
                val packet = shell.read()
                if (packet is AdbShellPacket.Exit) return
                if (packet !is AdbShellPacket.StdOut) continue
                for (byte in packet.payload) {
                    if (byte != '\n'.code.toByte()) { if (pending.size() < MAX_LINE) pending.write(byte.toInt()); continue }
                    val line = pending.toString("UTF-8")
                    pending.reset()
                    if (line.startsWith("{")) runCatching { onLine(line) }
                }
            }
        }
    }
}
