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
    SAVER("Low", 854, 1_000_000, 24),
    BALANCED("Medium", 1280, 3_000_000, 30),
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

    /** Null lets the app choose, which it does unless told otherwise. */
    var quality: Quality?
        get() = quality("quality")
        set(value) = prefs.edit { putString("quality", value?.name) }

    private fun quality(key: String) = Quality.entries.firstOrNull { it.name == prefs.getString(key, null) }

    /** What the automatic choice last settled on, so the next connection starts there. */
    fun settledQuality(metered: Boolean): Quality = quality("settled_$metered") ?: if (metered) Quality.BALANCED else Quality.HIGH
    fun saveSettledQuality(metered: Boolean, value: Quality) = prefs.edit { putString("settled_$metered", value.name) }

    var lastUsed: String?
        get() = prefs.getString("last", null)
        set(value) = prefs.edit { putString("last", value) }

    /** Keeps a small screen on top when leaving the app. */
    var floating: Boolean
        get() = prefs.getBoolean("floating", true)
        set(value) = prefs.edit { putBoolean("floating", value) }

    var sound: Sound
        get() = Sound.entries.firstOrNull { it.name == prefs.getString("sound", null) } ?: Sound.OFF
        set(value) = prefs.edit { putString("sound", value.name) }

    var padMode: PadMode
        get() = PadMode.entries.firstOrNull { it.name == prefs.getString("pad", null) } ?: if (prefs.getBoolean("swipe", false)) PadMode.SWIPE else PadMode.BUTTONS
        set(value) = prefs.edit { putString("pad", value.name) }

    var layout: RemoteLayout
        get() = RemoteLayout.decode(prefs.getString("layout", null))
        set(value) = prefs.edit { putString("layout", value.encode()) }

    /** The gesture guide has been offered, and either watched or put away. */
    var guided: Boolean
        get() = prefs.getBoolean("guided", false)
        set(value) = prefs.edit { putBoolean("guided", value) }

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
