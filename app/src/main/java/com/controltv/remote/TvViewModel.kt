package com.controltv.remote

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.controltv.remote.data.Quality
import com.controltv.remote.data.SleepTimer
import com.controltv.remote.data.SnapshotStore
import com.controltv.remote.data.Sound
import com.controltv.remote.data.Tv
import com.controltv.remote.data.TvStore
import com.controltv.remote.link.Ask
import com.controltv.remote.link.LinkNode
import com.controltv.remote.link.NotAllowed
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.net.AddressPolicy
import com.controltv.remote.scrcpy.ControlMessage
import com.controltv.remote.scrcpy.ScrcpySession
import com.controltv.remote.scrcpy.TvApp
import com.controltv.remote.scrcpy.VideoRenderer
import com.controltv.remote.security.EncryptedKeyStore
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.KadbOptions
import com.flyfishxu.kadb.TcpKeepAlive
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.KadbCertPolicy
import com.flyfishxu.kadb.exception.AdbPairAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed interface Link {
    data object Off : Link
    data class Connecting(val message: String) : Link
    data class On(val encrypted: Boolean) : Link
    data class Failed(val message: String, val canPair: Boolean = false) : Link
}

/** An error whose message is already written for the user. */
class UserError(message: String) : Exception(message)

/** The TV app answered, but the TV's own debugging service is off, or does not know this phone yet. */
private class DebuggingOff : Exception()

/** The TV's debugging service hung up, although some phone has used it before. */
private class HungUp(cause: Exception) : Exception(cause)

class TvViewModel(private val app: Application) : AndroidViewModel(app) {
    private val store = TvStore(app)
    private val snapshotsOnDisk = SnapshotStore(app)

    var tvs by mutableStateOf(store.tvs); private set
    var current by mutableStateOf<Tv?>(null); private set
    var link by mutableStateOf<Link>(Link.Off); private set
    var mirror by mutableStateOf(true); private set
    var quality by mutableStateOf(store.quality); private set
    var sound by mutableStateOf(store.sound); private set
    var videoSize by mutableStateOf(1280 to 720); private set
    var apps by mutableStateOf<List<TvApp>>(emptyList()); private set
    var loadingApps by mutableStateOf(false); private set
    var pinned by mutableStateOf<Set<String>?>(null); private set
    var latencyMs by mutableStateOf<Int?>(null); private set
    var hasPicture by mutableStateOf(false); private set
    var sleepTimer by mutableStateOf<SleepTimer?>(null); private set
    var swipePad by mutableStateOf(store.swipePad); private set
    var snapshots by mutableStateOf(store.tvs.mapNotNull { tv -> snapshotsOnDisk.load(tv.id)?.let { tv.id to it } }.toMap()); private set
    var notice by mutableStateOf<String?>(null)
    var appLock by mutableStateOf(store.appLock); private set
    var unlocked by mutableStateOf(!store.appLock)

    val renderer = VideoRenderer(
        requestKeyFrame = { session?.send(ControlMessage.resetVideo()) },
        onFirstFrame = { hasPicture = true },
    )

    @Volatile private var kadb: Kadb? = null
    @Volatile private var session: ScrcpySession? = null
    private var job: Job? = null
    private var tunnel: PhoneLink.Tunnel? = null

    init {
        KadbCert.configure(
            store = EncryptedKeyStore(app),
            policy = KadbCertPolicy(autoHealInvalidPrivateKey = false),
        )
    }

    fun save(tv: Tv) {
        tvs = if (tvs.any { it.id == tv.id }) tvs.map { if (it.id == tv.id) tv else it } else tvs + tv
        store.tvs = tvs
    }

    fun remove(tv: Tv) {
        tvs = tvs - tv
        store.tvs = tvs
        store.forget(tv.id)
        snapshots = snapshots - tv.id
        snapshotsOnDisk.delete(tv.id)
    }

    fun open(tv: Tv) {
        current = tv
        apps = store.apps(tv.id)
        pinned = store.pinned(tv.id)
        sleepTimer = store.sleepTimer(tv.id)
        connect()
    }

    fun leave() {
        disconnect()
        current = null
    }

    fun connect() {
        val tv = current ?: return
        val previous = job
        disconnect()
        link = Link.Connecting("Connecting…")
        job = viewModelScope.launch {
            previous?.join()
            run(tv)
        }
    }

    fun disconnect() {
        job?.cancel()
        link = Link.Off
        hasPicture = false
        latencyMs = null
        closeAsync(session, kadb)
        PhoneLink.drop()
    }

    fun changeMirror(value: Boolean) { mirror = value; restartSession() }
    fun changePicture(value: Quality) { mirror = true; quality = value; store.quality = value; restartSession() }
    fun changeSound(value: Sound) { sound = value; store.sound = value; restartSession() }
    fun changeSwipePad(value: Boolean) { swipePad = value; store.swipePad = value }
    fun changeAppLock(value: Boolean) { appLock = value; store.appLock = value }

    fun key(action: Int, code: Int, repeat: Int = 0) { session?.send(ControlMessage.key(action, code, repeat)) }
    fun press(code: Int) { key(ControlMessage.ACTION_DOWN, code); key(ControlMessage.ACTION_UP, code) }
    fun text(value: String) { ControlMessage.text(value).forEach { session?.send(it) } }
    fun launchApp(app: TvApp) { session?.send(ControlMessage.startApp(app.packageName)) }
    fun touch(action: Int, x: Int, y: Int) {
        val (w, h) = videoSize
        session?.send(ControlMessage.touch(action, x.coerceIn(0, w - 1), y.coerceIn(0, h - 1), w, h))
    }

    /** Applies a text-field edit to the TV as it happens, like a real keyboard. */
    fun typed(old: String, new: String) {
        val edit = TextEdit.between(old, new)
        repeat(edit.deletions) { press(KeyEvent.KEYCODE_DEL) }
        if (edit.insertion.isNotEmpty()) text(edit.insertion)
    }

    fun togglePin(app: TvApp) {
        val tv = current ?: return
        val now = shortcuts.map { it.packageName }.toSet()
        val next = if (app.packageName in now) now - app.packageName else now + app.packageName
        pinned = next
        store.savePinned(tv.id, next)
    }

    /** Pinned apps, or a sensible starting set until the user pins something. */
    val shortcuts: List<TvApp>
        get() = pinned?.let { p -> apps.filter { it.packageName in p } }
            ?: apps.filter { it.packageName in SUGGESTED || !it.isSystem }.sortedByDescending { it.packageName in SUGGESTED }.take(8)

    fun loadApps() {
        val tv = current ?: return
        if (loadingApps) return
        loadingApps = true
        background("Could not list the TV's apps") {
            try {
                val found = ScrcpySession.listApps(connected(), ::serverAsset)
                withContext(Dispatchers.Main) {
                    if (found.isNotEmpty() && current?.id == tv.id) { apps = found; store.saveApps(tv.id, found) }
                }
            } finally {
                loadingApps = false
            }
        }
    }

    fun startSleepTimer(minutes: Int) = background("Could not set the sleep timer") {
        val tv = current ?: return@background
        val k = connected()
        sleepTimer?.let { stopTimer(k, it) }
        val script = "sleep ${minutes * 60}; input keyevent ${KeyEvent.KEYCODE_SLEEP} # $TIMER_MARK"
        val pid = k.shell("nohup sh -c '$script' >/dev/null 2>&1 </dev/null & echo \$!").output.trim().toIntOrNull()
            ?: throw UserError("The TV did not accept the timer")
        setTimer(tv, SleepTimer(System.currentTimeMillis() + minutes * 60_000L, pid))
    }

    fun cancelSleepTimer() = background("Could not cancel the sleep timer") {
        val tv = current ?: return@background
        sleepTimer?.let { stopTimer(connected(), it) }
        setTimer(tv, null)
    }

    /**
     * Checks the marker first: the TV may have reused the process number for something else.
     * Needs -9 because the TV's shell ignores a normal kill until its countdown finishes.
     */
    private fun stopTimer(k: Kadb, timer: SleepTimer) {
        val running = "grep -q $TIMER_MARK /proc/${timer.pid}/cmdline 2>/dev/null"
        val left = k.shell("$running && kill -9 ${timer.pid} \$(pgrep -P ${timer.pid}); sleep 0.2; $running && echo running").output
        if ("running" in left) throw UserError("The TV kept the timer running. Try again.")
    }

    private suspend fun setTimer(tv: Tv, timer: SleepTimer?) = withContext(Dispatchers.Main) {
        store.saveSleepTimer(tv.id, timer)
        if (current?.id == tv.id) sleepTimer = timer
    }

    /** Remembers the last picture privately on this phone, for the TV's card on the home screen. */
    fun keepSnapshot(bitmap: Bitmap) {
        val tv = current ?: return
        snapshots = snapshots + (tv.id to bitmap)
        viewModelScope.launch(Dispatchers.IO) { snapshotsOnDisk.save(tv.id, bitmap) }
    }

    fun savePhoto(bitmap: Bitmap) = background("Could not save the picture") {
        snapshotsOnDisk.saveToGallery(bitmap)
        notice = "Saved to Pictures › Control TV"
    }

    private fun connected() = kadb?.takeIf { it.connectionCheck() } ?: throw UserError("Connect to the TV first")

    /** Returns what went wrong, or null once the TV trusts this phone. */
    suspend fun pair(tv: Tv, port: Int?, code: String): String? = withContext(Dispatchers.IO) {
        try {
            val id = tv.link
            // The TV cuts the name at a space.
            if (id == null) Kadb.pair(resolve(tv.host).first, port!!, code, "Control-TV")
            else {
                val ask = if (port == null) byteArrayOf(Ask.DEBUG_PAIRING) else byteArrayOf(Ask.DEBUG_PAIRING_AT, (port shr 8).toByte(), port.toByte())
                PhoneLink.Tunnel(app, id, *ask).use {
                    if (!it.prepare()) return@withContext if (port == null) PORT_NEEDED else PORT_WRONG
                    Kadb.pair(LOOPBACK, it.port, code, "Control-TV")
                }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Pairing failed", e)
            when {
                e is ConnectException -> PORT_WRONG
                e is UserError || e is UnknownHostException || e is SocketTimeoutException || e is NoRouteToHostException -> explain(e)
                else -> "The TV did not accept the code. Check that it is still on the TV's screen, or open a new one, and try again."
            }
        }
    }

    fun openAt(tv: Tv, port: Int) = tv.copy(port = port).let { save(it); open(it) }

    /** Wireless debugging changes port constantly; this moves the TV to 5555 until it next restarts. */
    fun useFixedPort() = background("Could not change the port") {
        val tv = current ?: return@background
        val k = connected()
        val (host, _) = resolve(tv.host)
        // The TV restarts its debugging service straight away, so losing the connection here is expected.
        try { k.open("tcpip:$FIXED_PORT").use { it.source.readUtf8() } } catch (_: IOException) {}
        withContext(Dispatchers.Main) {
            disconnect()
            link = Link.Connecting("Switching to port $FIXED_PORT…")
        }
        delay(1500) // let the old service stop first
        var open = false
        for (attempt in 1..10) {
            open = runCatching { Socket().use { it.connect(InetSocketAddress(host, FIXED_PORT), 2000) } }.isSuccess
            if (open) break
            delay(1000)
        }
        withContext(Dispatchers.Main) {
            if (open) save(tv.copy(port = FIXED_PORT))
            if (current?.id != tv.id) return@withContext
            if (open) {
                current = tv.copy(port = FIXED_PORT)
                notice = "Now using port $FIXED_PORT"
                connect()
            } else {
                link = Link.Failed("The TV did not open port $FIXED_PORT. Look up the current port on its Wireless debugging screen.", canPair = true)
            }
        }
    }

    fun resetIdentity() = background("Could not reset") {
        KadbCert.clear()
        withContext(Dispatchers.Main) { leave() }
        notice = "This phone's key was erased. Each TV will ask for permission again."
    }

    private fun background(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, failure, e)
                notice = "$failure: ${explain(e)}"
            }
        }
    }

    private fun restartSession() {
        hasPicture = false
        val s = session ?: return
        viewModelScope.launch(Dispatchers.IO) { s.close() }
    }

    private suspend fun run(tv: Tv) {
        var retries = 0
        var wasConnected = false
        var cutOffs = 0
        try {
            while (true) {
                try {
                    val id = tv.link
                    var selfManaged = true
                    var port = tv.port
                    link = Link.Connecting(
                        if (wasConnected) "Reconnecting…"
                        else "Connecting… If the TV asks, tick “Always allow from this computer”, then move left to Allow."
                    )
                    val (host, route) = if (id == null) withContext(Dispatchers.IO) { resolve(tv.host) } else {
                        val status = PhoneLink.status(app, id)
                        if (tv.name == LinkNode.UNNAMED && status.name != null) rename(tv, status.name)
                        if (!status.debugging) throw DebuggingOff()
                        selfManaged = status.selfManaged
                        tunnel?.close()
                        tunnel = withContext(Dispatchers.IO) { PhoneLink.Tunnel(app, id, Ask.DEBUGGING) }.also { port = it.port }
                        LOOPBACK to AddressPolicy.Route.TAILSCALE
                    }
                    val config = config(tv)
                    val started = try {
                        startWithTimeout(host, port, config)
                    } catch (e: IOException) {
                        // Through the TV app, a phone the TV does not know is simply cut off. Right after pairing the TV
                        // may also need a moment to remember this phone, so make sure before saying so.
                        val cutOff = e !is SocketTimeoutException && e !is ConnectException
                        if (id == null || wasConnected || !cutOff) throw e
                        if (++cutOffs < 3) {
                            Log.i(TAG, "Cut off, trying again: $e")
                            closeAsync(session, kadb)
                            delay(1000)
                            continue
                        }
                        throw if (selfManaged) HungUp(e) else DebuggingOff()
                    }
                    link = Link.On(encrypted = route == AddressPolicy.Route.TAILSCALE)
                    if (!selfManaged) letTvManageItself()
                    wasConnected = true
                    val since = System.nanoTime()
                    if (store.apps(tv.id).isEmpty()) loadApps()
                    val reason = coroutineScope {
                        val pinger = launch(Dispatchers.IO) { measureLatency() }
                        started.ended.await().also { pinger.cancel() }
                    }
                    hasPicture = false
                    if (config != config(tv)) continue // settings changed
                    if (System.nanoTime() - since > STABLE_NANOS) retries = 0
                    throw reason
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Connection problem", e)
                    closeAsync(session, kadb)
                    if (!wasConnected || e is UserError || e is NotAllowed || retries >= MAX_RETRIES) {
                        link = Link.Failed(explain(e), canPair = e is ConnectException || e is AdbPairAuthException || e is DebuggingOff || e is HungUp)
                        return
                    }
                    link = Link.Connecting("Connection lost. Reconnecting…")
                    delay(1000L shl retries++)
                }
            }
        } finally {
            closeAsync(session, kadb)
        }
    }

    private fun rename(tv: Tv, name: String) {
        val named = tv.copy(name = name)
        save(named)
        if (current?.id == tv.id) current = named
    }

    /**
     * Lets the TV app turn debugging back on after a restart, and update itself. Android would only save the second
     * permission to disk later, and lose it if the TV restarted before that.
     */
    private fun letTvManageItself() {
        val k = kadb ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                k.shell("pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS; appops set ${app.packageName} REQUEST_INSTALL_PACKAGES allow; appops write-settings")
            }.onSuccess { if (it.exitCode != 0) Log.w(TAG, "TV app setup: ${it.allOutput}") }.onFailure { Log.w(TAG, "TV app setup failed", it) }
        }
    }

    private fun config(tv: Tv) = ScrcpySession.Config(mirror, quality, sound, tv.display)

    private suspend fun measureLatency() {
        while (true) {
            latencyMs = if (current?.link != null) PhoneLink.roundTripMs else kadb?.let { k -> runCatching { ScrcpySession.ping(k) }.getOrNull() }
            delay(4000)
        }
    }

    /** A TV that declines, or whose prompt goes unseen, never replies at all, so give up after a while. */
    private suspend fun startWithTimeout(host: String, port: Int, config: ScrcpySession.Config) = coroutineScope {
        var timedOut = false
        val watchdog = launch {
            delay(APPROVAL_TIMEOUT_MS)
            timedOut = true
            withContext(Dispatchers.IO) { kadb?.close() } // unblocks the call below
        }
        try {
            withContext(Dispatchers.IO) { startSession(host, port, config) }
        } catch (e: IOException) {
            if (timedOut) throw UserError("The TV did not allow this phone. Try again and choose Allow on the TV.")
            throw e
        } finally {
            watchdog.cancel()
        }
    }

    private fun startSession(host: String, port: Int, config: ScrcpySession.Config): ScrcpySession {
        val k = kadb?.takeIf { it.connectionCheck() } ?: Kadb.create(
            host, port, CONNECT_TIMEOUT_MS, 0,
            KadbOptions(tcpKeepAlive = TcpKeepAlive(idleSeconds = 5, intervalSeconds = 3, probeCount = 4)),
        ).also { kadb = it }
        return ScrcpySession.start(
            k, ::serverAsset, config, renderer,
            onVideoSize = { w, h -> videoSize = w to h },
            onNotice = { notice = it },
        ).also { session = it }
    }

    private fun serverAsset() = app.assets.open(ScrcpySession.SERVER_ASSET)

    private fun resolve(host: String): Pair<String, AddressPolicy.Route> {
        val (address, route) = AddressPolicy.pick(InetAddress.getAllByName(host.trim()).toList())
            ?: throw UserError("Blocked: $host is a public internet address. Use the TV's Tailscale address so the connection is private.")
        if (route == AddressPolicy.Route.TAILSCALE && !vpnActive()) {
            throw UserError("Tailscale is off on this phone. Turn it on, then try again.")
        }
        return address.hostAddress!! to route
    }

    @Suppress("DEPRECATION")
    fun vpnActive(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    private fun explain(e: Throwable): String = when (e) {
        is UserError -> e.message!!
        is DebuggingOff -> LAST_STEP
        is HungUp -> "The TV closed the connection. Try again, or pair with a new code if it keeps happening."
        is NotAllowed -> "This TV does not know your phone. Go back, remove the TV, and add it again."
        is UnknownHostException -> "Address not found. Check the TV's address and that Tailscale is on."
        is SocketTimeoutException, is NoRouteToHostException ->
            if (current?.link != null) "The TV did not answer. It may be fully asleep or offline."
            else "The TV did not answer. It may be fully asleep, offline, or Tailscale may be off on the TV."
        is ConnectException -> "The TV is reachable, but debugging is not open on port ${current?.port}. Turn on Wireless debugging on the TV, then pair with a code."
        is AdbPairAuthException -> LAST_STEP
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Closing writes to the network, which Android forbids on the main thread. */
    private fun closeAsync(s: ScrcpySession?, k: Kadb?) {
        if (session === s) session = null
        if (kadb === k) kadb = null
        tunnel?.let { t -> tunnel = null; runCatching { t.close() } }
        if (s == null && k == null) return
        Thread {
            runCatching { s?.close() }
            runCatching { k?.close() }
        }.start()
    }

    override fun onCleared() = closeAsync(session, kadb)

    companion object {
        const val PORT_NEEDED = "The TV app could not find the code's port. Keep the code on the TV's screen and also type its port: the number after the colon."

        private const val PORT_WRONG = "Nothing answered on that port. Keep the code on the TV's screen and use the port shown with it."
        private const val TAG = "TvViewModel"
        private const val TIMER_MARK = "control_tv_timer"
        private val SUGGESTED = setOf(
            "com.google.android.youtube.tv", "com.netflix.ninja", "com.amazon.amazonvideo.livingroom",
            "in.startv.hotstar", "com.jio.media.stb.ondemand", "com.sonyliv", "com.disney.disneyplus",
            "com.spotify.tv.android", "com.apple.atve.androidtv.appletv", "com.plexapp.android",
        )
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val APPROVAL_TIMEOUT_MS = 45_000L
        private const val LOOPBACK = "127.0.0.1"
        private const val LAST_STEP = "One last step: the TV has to let this phone in. Tap Pair with a code to see how."
        private const val FIXED_PORT = 5555
        private const val MAX_RETRIES = 5
        private const val STABLE_NANOS = 30_000_000_000L
    }
}
