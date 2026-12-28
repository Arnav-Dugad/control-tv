package com.controltv.remote.data

import android.content.Context
import androidx.core.content.edit
import com.controltv.remote.scrcpy.TvApp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** [display] is 0 for the TV's own panel; other values address secondary displays. */
data class Tv(
    val name: String,
    val host: String,
    val port: Int = 5555,
    val id: String = UUID.randomUUID().toString(),
    val display: Int = 0,
) {
    /** The TV app's public key, when this TV runs Control TV; null when it is reached by address instead. */
    val link: String? get() = host.takeIf { it.startsWith(LINK) }?.removePrefix(LINK)

    companion object { const val LINK = "link:" }
}

/** A shut-down countdown running on the TV itself, so it still works after this phone disconnects. */
data class SleepTimer(val endsAt: Long, val pid: Int)

enum class Quality(val label: String, val maxSize: Int, val bitRate: Int, val fps: Int) {
    SAVER("Data saver", 854, 1_000_000, 24),
    BALANCED("Balanced", 1280, 3_000_000, 30),
    HIGH("High", 1920, 8_000_000, 60),
}

enum class Sound(val label: String) { OFF("TV only"), PHONE("Phone only"), BOTH("Both") }

class TvStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var tvs: List<Tv>
        get() = JSONArray(prefs.getString("tvs", "[]")).let { a ->
            List(a.length()) { a.getJSONObject(it) }
                .map { Tv(it.getString("name"), it.getString("host"), it.getInt("port"), it.getString("id"), it.optInt("display")) }
        }
        set(value) = prefs.edit {
            putString("tvs", JSONArray(value.map {
                JSONObject().put("name", it.name).put("host", it.host).put("port", it.port).put("id", it.id).put("display", it.display)
            }).toString())
        }

    var quality: Quality
        get() = Quality.entries.firstOrNull { it.name == prefs.getString("quality", null) } ?: Quality.BALANCED
        set(value) = prefs.edit { putString("quality", value.name) }

    var sound: Sound
        get() = Sound.entries.firstOrNull { it.name == prefs.getString("sound", null) } ?: Sound.OFF
        set(value) = prefs.edit { putString("sound", value.name) }

    var swipePad: Boolean
        get() = prefs.getBoolean("swipe", false)
        set(value) = prefs.edit { putBoolean("swipe", value) }

    fun apps(tvId: String): List<TvApp> = JSONArray(prefs.getString("apps_$tvId", "[]")).let { a ->
        List(a.length()) { a.getJSONObject(it) }
            .map { TvApp(it.getString("name"), it.getString("pkg"), it.getBoolean("system")) }
    }

    fun saveApps(tvId: String, apps: List<TvApp>) = prefs.edit {
        putString("apps_$tvId", JSONArray(apps.map {
            JSONObject().put("name", it.name).put("pkg", it.packageName).put("system", it.isSystem)
        }).toString())
    }

    /** Null until the user has pinned or unpinned something. */
    fun pinned(tvId: String): Set<String>? = prefs.getStringSet("pinned_$tvId", null)?.toSet()
    fun savePinned(tvId: String, packages: Set<String>) = prefs.edit { putStringSet("pinned_$tvId", packages) }

    fun sleepTimer(tvId: String): SleepTimer? = prefs.getString("sleep_$tvId", null)?.split(":")
        ?.let { SleepTimer(it[0].toLong(), it[1].toInt()) }?.takeIf { it.endsAt > System.currentTimeMillis() }
    fun saveSleepTimer(tvId: String, timer: SleepTimer?) = prefs.edit {
        if (timer == null) remove("sleep_$tvId") else putString("sleep_$tvId", "${timer.endsAt}:${timer.pid}")
    }

    fun forget(tvId: String) = prefs.edit { listOf("apps_", "pinned_", "sleep_").forEach { remove(it + tvId) } }

    var appLock: Boolean
        get() = prefs.getBoolean("lock", false)
        set(value) = prefs.edit { putBoolean("lock", value) }
}
