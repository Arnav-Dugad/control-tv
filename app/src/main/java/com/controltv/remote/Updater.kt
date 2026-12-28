package com.controltv.remote

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Release(val version: String, val url: String, val sha256: String, val size: Long)

sealed interface Update {
    data object None : Update
    data class Available(val release: Release) : Update
    data class Downloading(val release: Release, val progress: Float) : Update
    data class Ready(val release: Release, val file: File) : Update
    data class Installing(val release: Release) : Update
}

/**
 * Keeps the app current from its GitHub releases. The download must match the checksum GitHub lists, and Android
 * itself refuses any update that is not signed with the same private key as the installed app.
 */
object Updater {
    var state by mutableStateOf<Update>(Update.None); private set
    var checking by mutableStateOf(false); private set
    var notice by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var visible = false
    private var installWhenAllowed = false
    private var needsConfirmation = false

    /** The app came to the front. */
    fun onShown(context: Context, checkEveryMs: Long = CHECK_EVERY_MS) {
        val app = context.applicationContext
        visible = true
        val prefs = prefs(app)
        val last = prefs.getString(LAST_VERSION, null)
        if (last != BuildConfig.VERSION_NAME) {
            prefs.edit { putString(LAST_VERSION, BuildConfig.VERSION_NAME) }
            folder(app).deleteRecursively()
            if (last != null) notice = "Updated to version ${BuildConfig.VERSION_NAME}"
        }
        if (installWhenAllowed) {
            installWhenAllowed = false
            if (app.packageManager.canRequestPackageInstalls()) return install(app)
        }
        if (System.currentTimeMillis() - prefs.getLong(LAST_CHECK, 0) > checkEveryMs) check(app, asked = false)
    }

    /** The app left the front: a good moment to update without interrupting anyone. */
    fun onHidden(context: Context, idle: Boolean) {
        visible = false
        if (idle && !needsConfirmation && state is Update.Ready && context.packageManager.canRequestPackageInstalls()) install(context)
    }

    /** For the TV, where nobody opens the app for months: updates while the screen is closed and nothing is connected. */
    suspend fun updateUnattended(context: Context, idle: () -> Boolean) = withContext(Dispatchers.Main) {
        if (visible) return@withContext
        check(context, asked = false)
        job?.join()
        if (!visible && idle()) onHidden(context, idle = true)
    }

    fun check(context: Context, asked: Boolean) {
        val app = context.applicationContext
        if (job?.isActive == true || state is Update.Installing) return
        job = scope.launch {
            checking = true
            try {
                val release = withContext(Dispatchers.IO) { latest() }
                prefs(app).edit { putLong(LAST_CHECK, System.currentTimeMillis()) }
                if (release == null || !isNewer(release.version, BuildConfig.VERSION_NAME)) {
                    state = Update.None
                    if (asked) notice = "You have the latest version"
                    return@launch
                }
                // Leave big downloads on mobile data for the user to start.
                val metered = app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                state = Update.Available(release)
                checking = false
                if (!metered) fetch(app, release)
            } catch (e: IOException) {
                fail("Could not check for updates", e, asked)
            } finally {
                checking = false
            }
        }
    }

    fun download(context: Context, release: Release) {
        if (job?.isActive == true) return
        job = scope.launch {
            try { fetch(context.applicationContext, release) } catch (e: IOException) { fail("Could not download the update", e, true) }
        }
    }

    private fun fail(what: String, e: Exception, tell: Boolean) {
        Log.w(TAG, what, e)
        (state as? Update.Downloading)?.let { state = Update.Available(it.release) }
        if (tell) notice = "$what. Check your connection and try again."
    }

    private fun latest(): Release? {
        val c = open("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        return try {
            if (c.responseCode == HttpURLConnection.HTTP_NOT_FOUND) return null
            if (c.responseCode != HttpURLConnection.HTTP_OK) throw IOException("GitHub answered ${c.responseCode}")
            val json = JSONObject(c.inputStream.bufferedReader().readText())
            val assets = json.getJSONArray("assets")
            (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }?.let {
                val url = it.getString("browser_download_url")
                val digest = it.optString("digest")
                if (!url.startsWith("https://github.com/${BuildConfig.UPDATE_REPO}/releases/") || !digest.startsWith("sha256:"))
                    throw IOException("Unexpected release file")
                Release(json.getString("tag_name").removePrefix("v"), url, digest.removePrefix("sha256:"), it.getLong("size"))
            }
        } catch (e: org.json.JSONException) {
            throw IOException("Unreadable release", e)
        } finally {
            c.disconnect()
        }
    }

    private suspend fun fetch(app: Context, release: Release) {
        val file = File(folder(app), "${release.sha256}.apk")
        val done = withContext(Dispatchers.IO) { file.exists() && sha256(file) == release.sha256 }
        if (!done) {
            state = Update.Downloading(release, 0f)
            withContext(Dispatchers.IO) {
                file.parentFile!!.deleteRecursively()
                file.parentFile!!.mkdirs()
                val part = File(file.path + ".part")
                val c = open(release.url)
                try {
                    if (c.responseCode != HttpURLConnection.HTTP_OK) throw IOException("GitHub answered ${c.responseCode}")
                    c.inputStream.use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            var shown = 0
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                if (total > release.size) throw IOException("The download is larger than expected")
                                output.write(buffer, 0, n)
                                val percent = (total * 100 / release.size).toInt()
                                if (percent != shown) {
                                    shown = percent
                                    withContext(Dispatchers.Main) { state = Update.Downloading(release, percent / 100f) }
                                }
                            }
                        }
                    }
                } finally {
                    c.disconnect()
                }
                if (sha256(part) != release.sha256) { part.delete(); throw IOException("The download is damaged") }
                if (!part.renameTo(file)) throw IOException("Could not store the download")
            }
        }
        state = Update.Ready(release, file)
    }

    fun install(context: Context) {
        val app = context.applicationContext
        val ready = state as? Update.Ready ?: return
        if (!app.packageManager.canRequestPackageInstalls()) {
            installWhenAllowed = true
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        state = Update.Installing(ready.release)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { commit(app, ready.file) }
            } catch (e: Exception) {
                Log.w(TAG, "Install failed", e)
                state = ready
                notice = "Could not install the update"
            }
        }
    }

    private fun commit(app: Context, file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName) // the system rejects a file for any other app
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            setSize(file.length())
        }
        installer.openSession(installer.createSession(params)).use { session ->
            try {
                session.openWrite("app.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = PendingIntent.getBroadcast(
                    app, 0, Intent(app, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE, // the installer adds its result
                )
                session.commit(result.intentSender)
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
        }
    }

    internal fun onInstallResult(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        val release = (state as? Update.Installing)?.release
        if (release != null) state = File(folder(context), "${release.sha256}.apk").let { if (it.exists()) Update.Ready(release, it) else Update.Available(release) }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            needsConfirmation = true
            val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            if (visible && confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            else context.packageManager.packageInstaller.runCatching { abandonSession(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)) }
        } else {
            Log.w(TAG, "Install status $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            if (status != PackageInstaller.STATUS_FAILURE_ABORTED) notice = "Could not install the update"
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "ControlTV")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Compares dotted versions number by number, so 1.10 is newer than 1.9. */
    internal fun isNewer(candidate: String, installed: String): Boolean {
        val a = candidate.split('.').map { it.toIntOrNull() ?: return false }
        val b = installed.split('.').map { it.toIntOrNull() ?: return false }
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun folder(app: Context) = File(app.cacheDir, "update")
    private fun prefs(app: Context) = app.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private const val TAG = "Updater"
    private const val LAST_CHECK = "checked"
    private const val LAST_VERSION = "version"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
}

/** Receives Android's answer to an install request. Not exported, so only the system can reach it. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.onInstallResult(context, intent)
}
