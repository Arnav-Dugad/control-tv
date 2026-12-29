package com.controltv.remote.tv

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.media.tv.TvInputManager
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.system.exitProcess

/**
 * Tells the phone what is playing, how loud the TV is, and what its apps look like, and jumps to another moment in a film
 * when asked. The phone starts this over the
 * debugging link, from the installed TV app, and it ends with that link. It runs as the TV's debugging user, which may
 * already see all of this, so the TV app itself needs no further permissions. Each line printed is one JSON message.
 */
object Reporter {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            @Suppress("DEPRECATION") Looper.prepareMainLooper()
            val context = shellContext()
            when (args.firstOrNull()) {
                "pictures" -> pictures(context, args.drop(1))
                "inputs" -> inputs(context)
                else -> watch(context)
            }
        } catch (e: Throwable) {
            System.err.println("Reporter failed: $e")
        }
        System.out.flush()
        exitProcess(0) // system threads would keep it alive
    }

    /**
     * There is no app process here, so make the framework's own context, and use it under the shell's name. Android's
     * limits on its private parts apply to apps, not to the debugging user. If this fails, the remote works without it.
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun shellContext(): Context {
        val type = Class.forName("android.app.ActivityThread")
        // Normally part of starting an app; the media service cannot be found without it.
        runCatching { type.getDeclaredMethod("initializeMainlineModules").apply { isAccessible = true }.invoke(null) }
        val thread = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        type.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, thread)
        type.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(thread, true)
        val system = type.getDeclaredMethod("getSystemContext").apply { isAccessible = true }.invoke(thread) as Context
        return object : ContextWrapper(system) {
            override fun getPackageName() = "com.android.shell"
            override fun getOpPackageName() = "com.android.shell"
            override fun getApplicationContext(): Context = this
        }
    }

    private fun watch(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java)
        val sessions = context.getSystemService(MediaSessionManager::class.java)
        // The link closing shows up as the end of the input.
        thread(isDaemon = true) {
            generateSequence { readlnOrNull() }.forEach { line -> runCatching { obey(line, sessions) }.onFailure { System.err.println("Could not do that: $it") } }
            exitProcess(0)
        }
        val power = context.getSystemService(PowerManager::class.java)
        val activities = context.getSystemService(ActivityManager::class.java)
        var awake: Boolean? = null
        var front = ""
        var lastVolume = ""
        var last: Playing? = null
        var tick = 0
        while (true) {
            val volume = runCatching { volume(audio) }.getOrNull()?.toString()
            if (volume != null && volume != lastVolume) { lastVolume = volume; say(volume) }
            val lit = runCatching { power.isInteractive }.getOrNull()
            if (lit != null && lit != awake) { awake = lit; say(JSONObject().put("awake", lit).toString()) }
            if (tick++ % 5 == 0) {
                @Suppress("DEPRECATION")
                val top = runCatching { activities.getRunningTasks(1).firstOrNull()?.topActivity?.packageName }.getOrNull()
                if (top != null && top != front) { front = top; say(JSONObject().put("front", top).toString()) }
                val now = runCatching { playing(context, sessions) }.getOrNull()
                if (now == null) { if (last != null || tick == 1) say(JSONObject().put("playing", JSONObject.NULL).toString()) }
                else if (!now.continues(last)) say(now.toJson(withArt = now.artKey != last?.artKey).toString())
                last = now
            }
            Thread.sleep(150)
        }
    }

    /** The only thing the phone may ask of a running reporter: "seek", an app, and milliseconds. */
    private fun obey(line: String, sessions: MediaSessionManager) {
        val words = line.trim().split(' ')
        if (words.size != 3 || words[0] != "seek") return
        val to = words[2].toLong().coerceAtLeast(0)
        sessions.getActiveSessions(null).firstOrNull { it.packageName == words[1] }?.transportControls?.seekTo(to)
    }

    private fun say(line: String) {
        println(line)
        if (System.out.checkError()) exitProcess(0)
    }

    private fun volume(audio: AudioManager): JSONObject? {
        if (audio.isVolumeFixed) return null // a soundbar or receiver keeps its own level
        val stream = AudioManager.STREAM_MUSIC
        val muted = audio.isStreamMute(stream)
        return JSONObject().put("volume", JSONArray().put(audio.getStreamVolume(stream)).put(audio.getStreamMaxVolume(stream)).put(muted))
    }

    private class Playing(
        val pkg: String, val app: String, val title: String, val by: String, val playing: Boolean, val skips: Boolean, val seeks: Boolean,
        val position: Long, val duration: Long, val speed: Float, val at: Long, val art: Bitmap?,
    ) {
        /** The bitmap is a new copy every time, so recognise it by what it belongs to. */
        val artKey = "$pkg|$title|$by|${art != null}"

        /** True when the phone, counting on from [before], would already show the right thing. */
        fun continues(before: Playing?): Boolean {
            if (before == null || artKey != before.artKey || playing != before.playing || duration != before.duration || skips != before.skips || seeks != before.seeks) return false
            val expected = before.position + if (playing) ((at - before.at) * speed).toLong() else 0
            return abs(position - expected) < 1500 && speed == before.speed
        }

        fun toJson(withArt: Boolean) = JSONObject().put(
            "playing",
            JSONObject().put("pkg", pkg).put("app", app).put("title", title).put("by", by).put("on", playing).put("skips", skips).put("seeks", seeks)
                .put("position", position).put("duration", duration).put("speed", speed.toDouble()).put("newArt", withArt)
                .apply { if (withArt && art != null) put("art", encode(art, 640, 82)) },
        )
    }

    private fun playing(context: Context, sessions: MediaSessionManager): Playing? {
        val active = sessions.getActiveSessions(null).mapNotNull { c -> c.playbackState?.let { c to it } }
        val (controller, state) = active.firstOrNull { it.second.isActive } ?: active.firstOrNull { it.second.state == PlaybackState.STATE_PAUSED } ?: return null
        return describe(context, controller, state)
    }

    private fun describe(context: Context, controller: MediaController, state: PlaybackState): Playing? {
        val data = controller.metadata
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { data?.getText(it)?.toString()?.takeIf(String::isNotBlank) }?.take(200).orEmpty()
        val title = text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE)
        val pm = context.packageManager
        val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(controller.packageName, 0)).toString() }.getOrDefault("")
        if (title.isEmpty() && app.isEmpty()) return null
        val now = SystemClock.elapsedRealtime()
        val moving = state.state == PlaybackState.STATE_PLAYING
        val speed = state.playbackSpeed.takeIf { it > 0f } ?: 1f
        val position = state.position + if (moving && state.lastPositionUpdateTime > 0) ((now - state.lastPositionUpdateTime) * speed).toLong() else 0
        return Playing(
            controller.packageName, app, title,
            text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM),
            state.isActive, state.actions and (PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            state.actions and PlaybackState.ACTION_SEEK_TO != 0L,
            position.coerceAtLeast(0), data?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0, speed, now,
            listOf(MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                .firstNotNullOfOrNull { data?.getBitmap(it) },
        )
    }

    /** The sockets a console or player can be plugged into, by the names shown in the TV's own menu. */
    private fun inputs(context: Context) {
        val tv = context.getSystemService(TvInputManager::class.java) ?: return
        for (input in tv.tvInputList) {
            if (!input.isPassthroughInput || input.isHidden(context)) continue
            val name = (input.loadCustomLabel(context) ?: input.loadLabel(context) ?: continue).toString()
            val state = runCatching { tv.getInputState(input.id) }.getOrDefault(TvInputManager.INPUT_STATE_CONNECTED)
            say(JSONObject().put("id", input.id).put("name", name).put("connected", state != TvInputManager.INPUT_STATE_DISCONNECTED).toString())
        }
    }

    /** The wide artwork TV apps bring for the home screen, or else their icon. */
    private fun pictures(context: Context, packages: List<String>) {
        val pm = context.packageManager
        val launchable = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), PackageManager.ResolveInfoFlags.of(0),
        ).associateBy { it.activityInfo.packageName }
        for (name in packages) {
            val line = runCatching {
                val activity = launchable[name]?.activityInfo
                val banner = activity?.loadBanner(pm) ?: runCatching { pm.getApplicationBanner(name) }.getOrNull()
                val picture = if (banner != null) draw(banner, 320, 180) else draw(activity?.loadIcon(pm) ?: pm.getApplicationIcon(name), 144, 144)
                JSONObject().put("pkg", name).put("wide", banner != null).put("image", encode(picture, 320, 85)).toString()
            }.getOrNull() ?: continue
            say(line)
        }
    }

    private fun draw(drawable: Drawable, width: Int, height: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(it))
    }

    private fun encode(bitmap: Bitmap, maxSide: Int, quality: Int): String {
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val scale = maxSide.toFloat() / maxOf(soft.width, soft.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(soft, (soft.width * scale).toInt().coerceAtLeast(1), (soft.height * scale).toInt().coerceAtLeast(1), true) else soft
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, it) }.toByteArray()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}
