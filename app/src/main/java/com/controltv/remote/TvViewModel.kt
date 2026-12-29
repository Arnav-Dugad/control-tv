package com.controltv.remote

import kotlinx.coroutines.async
import com.controltv.remote.tv.Lasting
import com.controltv.remote.link.InUse
import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.controltv.remote.data.AppPictures
import com.controltv.remote.data.PadMode
import com.controltv.remote.data.RemoteLayout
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
import com.controltv.remote.scrcpy.AdaptiveQuality
import com.controltv.remote.scrcpy.AppPicture
import com.controltv.remote.scrcpy.ControlMessage
import com.controltv.remote.scrcpy.NowPlaying
import com.controltv.remote.scrcpy.ScrcpySession
import com.controltv.remote.scrcpy.TvApp
import com.controltv.remote.scrcpy.TvCare
import com.controltv.remote.scrcpy.TvInput
import com.controltv.remote.scrcpy.TvReports
import com.controltv.remote.scrcpy.Volume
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
    /** Another phone has the remote. This one gets it when that one is done, or when someone here takes over. */
    data class Busy(val by: String) : Link
    data class Failed(val message: String, val canPair: Boolean = false) : Link
}

/** One line of the connection check. */
data class CheckStep(val name: String, val state: State = State.WAITING, val detail: String? = null, val fix: Fix? = null) {
    enum class State { WAITING, RUNNING, GOOD, PROBLEM }
    enum class Fix { INTERNET, PAIR }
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
    /** What was asked for in the settings; null leaves the choice to [adaptive]. */
    var chosenQuality by mutableStateOf(store.quality); private set
    /** The picture in use right now. */
    var level by mutableStateOf(store.quality ?: Quality.BALANCED); private set
    var volume by mutableStateOf<Volume?>(null); private set
    var playing by mutableStateOf<NowPlaying?>(null); private set
    var pictures by mutableStateOf<Map<String, AppPicture>>(emptyMap()); private set
    /** The app is shown as a small screen on top of others. */
    var floating by mutableStateOf(false)
    /** The ID of a TV whose code was read by the phone's own camera app. */
    var scanned by mutableStateOf<String?>(null)
    /** True while the TV that was just connected opens for the first time. */
    var justJoined = false
    /** Set when [scanned] came from this app's own scanner. */
    var startPairing = false
    var floatWhenLeaving by mutableStateOf(store.floating); private set
    var check by mutableStateOf<List<CheckStep>?>(null); private set
    /** Set while the picture is on screen; returns the frame showing now. */
    var currentFrame: (() -> Bitmap?)? = null
    var sound by mutableStateOf(store.sound); private set
    var videoSize by mutableStateOf(1280 to 720); private set
    var apps by mutableStateOf<List<TvApp>>(emptyList()); private set
    var loadingApps by mutableStateOf(false); private set
    var pinned by mutableStateOf<Set<String>?>(null); private set
    var latencyMs by mutableStateOf<Int?>(null); private set
    var hasPicture by mutableStateOf(false); private set
    var sleepTimer by mutableStateOf<SleepTimer?>(null); private set
    var padMode by mutableStateOf(store.padMode); private set
    var layout by mutableStateOf(store.layout); private set
    var guided by mutableStateOf(store.guided); private set
    /** Whether the TV's screen is on. Null on a TV that does not say. */
    var awake by mutableStateOf<Boolean?>(null); private set
    /** The app on the TV's screen. Null on a TV that does not say. */
    var front by mutableStateOf<String?>(null); private set
    /** The TV's sockets; null until asked for. */
    var inputs by mutableStateOf<List<TvInput>?>(null); private set
    var care by mutableStateOf<TvCare?>(null); private set
    /** What the TV is being asked to do in its care screen. */
    var caring by mutableStateOf<String?>(null); private set
    var snapshots by mutableStateOf(store.tvs.mapNotNull { tv -> snapshotsOnDisk.load(tv.id)?.let { tv.id to it } }.toMap()); private set
    var notice by mutableStateOf<String?>(null)
    var appLock by mutableStateOf(store.appLock); private set
    var unlocked by mutableStateOf(!store.appLock)

    val renderer = VideoRenderer(onFirstFrame = { hasPicture = true })

    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val picturesOnDisk = AppPictures(app)
    private val levels = Channel<Quality>(Channel.CONFLATED)
    private var adaptive = AdaptiveQuality(level, Quality.HIGH)
    private var checking: Job? = null
    private var fetchingPictures = false

    @Volatile private var kadb: Kadb? = null
    @Volatile private var session: ScrcpySession? = null
    private var job: Job? = null
    private var tunnel: PhoneLink.Tunnel? = null
    private var turn: PhoneLink.Turn? = null
    private var insist = false
    private var reports: TvReports? = null
    /** Until then, silence only means that the TV is starting up again. */
    @Volatile private var restartingUntil = 0L
    private var mouseIn: ScrcpySession? = null
    /** The connection was given up because the TV stopped answering. */
    @Volatile private var stuck = false
    /** What the TV itself said last. */
    @Volatile private var lastAwake: Boolean? = null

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

    /** The app came to the front: connect, or if no TV is chosen yet, get the link to the likeliest one ready. */
    fun onShown() {
        if (current != null) connect()
        else tvs.sortedByDescending { it.id == store.lastUsed }.firstNotNullOfOrNull { it.link }?.let { PhoneLink.warm(app, it) }
    }

    fun open(tv: Tv) {
        tv.link?.let { PhoneLink.warm(app, it) }
        store.lastUsed = tv.id
        current = tv
        apps = store.apps(tv.id).filter { it.packageName != app.packageName }
        pinned = store.pinned(tv.id)
        sleepTimer = store.sleepTimer(tv.id)
        viewModelScope.launch(Dispatchers.IO) { loadPictures() }
        connect()
    }

    fun leave() {
        closeCheck()
        disconnect(keepLink = true)
        restartingUntil = 0
        inputs = null
        care = null
        current = null
    }

    fun connect() {
        val tv = current ?: return
        val previous = job
        disconnect(keepLink = link !is Link.Failed)
        link = Link.Connecting("Connecting…")
        job = viewModelScope.launch {
            previous?.join()
            run(tv)
        }
    }

    /** Takes the remote from the phone that has it. */
    fun takeOver() { connect(); insist = true }

    fun disconnect(keepLink: Boolean = false) {
        job?.cancel()
        turn?.release()
        turn = null
        insist = false
        link = Link.Off
        freezePicture()
        latencyMs = null
        forgetReports()
        closeAsync(session, kadb)
        if (!keepLink) PhoneLink.drop()
    }

    fun changeMirror(value: Boolean) { mirror = value; restartSession() }
    /** Null means automatic. */
    fun changePicture(value: Quality?) {
        chosenQuality = value
        store.quality = value
        val target = value ?: startingLevel()
        if (mirror && session != null) levels.trySend(target) else level = target
        if (!mirror) changeMirror(true)
    }
    fun changeFloating(value: Boolean) { floatWhenLeaving = value; store.floating = value }
    fun changeSound(value: Sound) { sound = value; store.sound = value; restartSession() }
    fun changePadMode(value: PadMode) {
        if (padMode == PadMode.POINTER && value != PadMode.POINTER) mouseIn?.let { mouseIn = null; it.send(ControlMessage.unplugMouse()) }
        padMode = value
        store.padMode = value
    }
    fun changeLayout(value: RemoteLayout) { layout = value; store.layout = value }
    fun guideSeen() { guided = true; store.guided = true }
    fun changeAppLock(value: Boolean) { appLock = value; store.appLock = value }

    /** When a volume key was last used, so the remote can show the level. */
    var volumeTouched by mutableLongStateOf(-10_000L); private set

    fun key(action: Int, code: Int, repeat: Int = 0) {
        if (action == ControlMessage.ACTION_DOWN && code in VOLUME_KEYS) volumeTouched = SystemClock.uptimeMillis()
        session?.send(ControlMessage.key(action, code, repeat))
    }
    fun press(code: Int) { key(ControlMessage.ACTION_DOWN, code); key(ControlMessage.ACTION_UP, code) }
    fun text(value: String) { ControlMessage.text(value).forEach { session?.send(it) } }
    fun launchApp(app: TvApp) { session?.send(ControlMessage.startApp(app.packageName)) }
    fun touch(action: Int, x: Int, y: Int) {
        val (w, h) = videoSize
        session?.send(ControlMessage.touch(action, x.coerceIn(0, w - 1), y.coerceIn(0, h - 1), w, h))
    }

    /** Moves the TV's own mouse pointer, which appears with the first movement and leaves with the pointer mode. */
    fun pointer(dx: Int, dy: Int, pressed: Boolean, wheel: Int = 0) {
        val s = session ?: return
        if (mouseIn !== s) { mouseIn = s; s.send(ControlMessage.plugMouse()) }
        s.send(ControlMessage.mouse(dx, dy, pressed, wheel))
    }

    /** Jumps to a moment in what is playing. The bar goes there at once; the TV's next report corrects it if needed. */
    fun seek(ms: Long) {
        val now = playing ?: return
        val to = reports ?: return
        playing = now.movedTo(ms, SystemClock.elapsedRealtime())
        viewModelScope.launch(Dispatchers.IO) { runCatching { to.seek(now.packageName, ms) }.onFailure { Log.w(TAG, "Could not seek", it) } }
    }

    fun turnOn() = press(KeyEvent.KEYCODE_WAKEUP)

    /** Turning off shows at once, while there is still a picture to fold away. If the TV stays on after all, so does this. */
    fun togglePower() {
        press(KeyEvent.KEYCODE_POWER)
        if (awake != true) return
        awake = false
        viewModelScope.launch { delay(4000); if (awake == false) awake = lastAwake }
    }

    fun loadInputs() = background("Could not list the TV's inputs") { inputs = TvReports.inputs(connected()) }

    /** Opens a socket by name, the way the TV's own input menu does. */
    fun openInput(input: TvInput) = background("Could not switch the input") {
        val address = "content://android.media.tv/passthrough/" + Uri.encode(input.id).replace("'", "%27")
        val answer = connected().shell("am start -a android.intent.action.VIEW -d '$address'")
        if ("Error" in answer.allOutput) throw UserError("The TV did not switch to ${input.name}")
    }

    fun loadCare() = background("Could not check the TV's storage") {
        TvCare.parse(connected().shell(TvCare.COMMAND).output)?.let { care = it }
    }

    fun clearCaches() = tend("Clearing temporary files…", "Could not clear temporary files") { k ->
        val before = TvCare.parse(k.shell(TvCare.COMMAND).output)?.free
        k.shell("pm trim-caches 999G")
        val now = TvCare.parse(k.shell(TvCare.COMMAND).output)
        care = now
        val freed = if (now != null && before != null) (now.free - before) / 1_000_000 else 0
        notice = if (freed > 0) "Freed $freed MB on the TV" else "The TV had no temporary files to clear"
    }

    /** Ends an app that hangs. The next start is a fresh one. */
    fun closeApp(app: TvApp) = tend("Closing ${app.name}…", "Could not close ${app.name}") { k ->
        k.shell("am force-stop ${known(app)}")
        notice = "${app.name} is closed"
    }

    fun removeApp(app: TvApp) = tend("Removing ${app.name}…", "Could not remove ${app.name}") { k ->
        if ("Success" !in k.shell("pm uninstall --user 0 ${known(app)}").allOutput) throw UserError("The TV did not allow it")
        val tv = current
        withContext(Dispatchers.Main) {
            apps = apps - app
            tv?.let { store.saveApps(it.id, apps) }
            notice = "${app.name} is removed from the TV"
        }
        care = TvCare.parse(k.shell(TvCare.COMMAND).output)
    }

    fun restartTv() = background("Could not restart the TV") {
        val k = connected()
        restartingUntil = SystemClock.elapsedRealtime() + RESTART_MS
        // The TV hangs up while it goes down, so an error here is what success looks like.
        runCatching { k.shell("svc power reboot || reboot") }
        delay(1500)
        closeAsync(session, kadb) // some TVs go down without saying goodbye
    }

    private fun tend(what: String, failure: String, block: suspend (Kadb) -> Unit) {
        if (caring != null) return
        caring = what
        background(failure) { try { block(connected()) } finally { caring = null } }
    }

    /** Only names the TV itself listed may become part of a command. */
    private fun known(app: TvApp) = app.packageName.takeIf { name -> apps.any { it.packageName == name } && Regex("""[A-Za-z][\w.]*""").matches(name) } ?: throw UserError("Unknown app")

    private fun forgetReports() {
        volume = null
        playing = null
        awake = null
        lastAwake = null
        front = null
        reports = null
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
                val found = ScrcpySession.listApps(connected(), ::serverAsset).filter { it.packageName != app.packageName }
                withContext(Dispatchers.Main) {
                    if (found.isNotEmpty() && current?.id == tv.id) { apps = found; store.saveApps(tv.id, found) }
                }
                loadPictures()
                fetchPictures()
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

    /** Keeps the frame showing now as the last picture, to look at until the next live one. */
    private fun freezePicture() {
        if (hasPicture) currentFrame?.invoke()?.let(::keepSnapshot)
        hasPicture = false
    }

    private suspend fun loadPictures() {
        val names = apps.map { it.packageName }
        val found = picturesOnDisk.load(names)
        withContext(Dispatchers.Main) { pictures = pictures + found }
    }

    /** Asks the TV for the artwork of apps this phone has none of, starting with the ones on the remote itself. */
    private fun fetchPictures() {
        if (fetchingPictures) return
        fetchingPictures = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val k = kadb ?: return@launch
                val missing = picturesOnDisk.missing((shortcuts + apps).map { it.packageName }.distinct())
                missing.chunked(40).forEach { some ->
                    TvReports.pictures(k, some) { name, picture ->
                        picturesOnDisk.save(name, picture)
                        viewModelScope.launch { pictures = pictures + (name to picture) }
                    }
                }
            } catch (e: Exception) {
                Log.i(TAG, "No app pictures: $e")
            } finally {
                fetchingPictures = false
            }
        }
    }

    private fun startingLevel(): Quality {
        val metered = connectivity.isActiveNetworkMetered
        adaptive = AdaptiveQuality(store.settledQuality(metered), ceiling(metered))
        return adaptive.level
    }

    private fun ceiling(metered: Boolean) = if (metered) Quality.BALANCED else Quality.HIGH

    private fun restartSession() {
        freezePicture()
        val s = session ?: return
        viewModelScope.launch(Dispatchers.IO) { s.close() }
    }

    private suspend fun run(tv: Tv) {
        var retries = 0
        var wasConnected = false
        var cutOffs = 0
        var inUse: InUse? = null
        levels.tryReceive()
        level = chosenQuality ?: startingLevel()
        try {
            while (true) {
                try {
                    val id = tv.link
                    var port = tv.port
                    inUse?.let { by -> inUse = null; turn = waitForTurn(id!!, by) }
                    if (SystemClock.elapsedRealtime() >= restartingUntil) link = Link.Connecting(
                        if (wasConnected) "Reconnecting…"
                        else "Connecting… If the TV asks, tick “Always allow from this computer”, then move left to Allow."
                    )
                    val (host, route) = if (id == null) withContext(Dispatchers.IO) { resolve(tv.host) } else {
                        tunnel?.close()
                        tunnel = withContext(Dispatchers.IO) { PhoneLink.Tunnel(app, id, Ask.DEBUGGING) }.also { port = it.port }
                        // Both at once, to save a trip to the TV and back.
                        val ready = coroutineScope {
                            val opening = async { tunnel!!.prepare() }
                            if (turn == null) turn = PhoneLink.takeTurn(app, id, insist.also { insist = false })
                            opening.await()
                        }
                        // Only when the TV cannot do it is there a reason to ask why.
                        if (!ready) {
                            PhoneLink.status(app, id)
                            throw DebuggingOff()
                        }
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
                        throw if (PhoneLink.status(app, id).selfManaged) HungUp(e) else DebuggingOff()
                    }
                    link = Link.On(encrypted = route == AddressPolicy.Route.TAILSCALE)
                    wasConnected = true
                    // A TV that answers right after being asked to restart has yet to go down.
                    if (SystemClock.elapsedRealtime() > restartingUntil - RESTART_MS + GOING_DOWN_MS) restartingUntil = 0
                    val since = System.nanoTime()
                    if (store.apps(tv.id).isEmpty()) loadApps() else fetchPictures()
                    val reason = coroutineScope {
                        val pinger = launch(Dispatchers.IO) { measureLatency() }
                        val reports = launch(Dispatchers.IO) { followReports() }
                        if (id != null) launch {
                            val status = runCatching { PhoneLink.status(app, id) }.getOrNull() ?: return@launch
                            if (!status.selfManaged || !status.lasting) letTvManageItself()
                            if (tv.name == LinkNode.UNNAMED && status.name != null) rename(tv, status.name)
                        }
                        else launch(Dispatchers.IO) { runCatching { kadb?.shell(Lasting.PHONE_PERMISSION) } }
                        val mine = turn
                        val watcher = launch { mine?.lostTo()?.let { throw InUse(it) } }
                        try { hold(started, tv) } finally { pinger.cancel(); reports.cancel(); watcher.cancel() }
                    } ?: continue // settings changed
                    freezePicture()
                    if (System.nanoTime() - since > STABLE_NANOS) retries = 0
                    throw reason
                } catch (e: CancellationException) {
                    throw e
                } catch (e: InUse) {
                    freezePicture()
                    closeAsync(session, kadb)
                    turn = null
                    inUse = e
                } catch (e: Exception) {
                    Log.w(TAG, "Connection problem", e)
                    // The same picture would only get stuck again.
                    val wasStuck = stuck || e.message.orEmpty().contains("send timeout")
                    stuck = false
                    if (chosenQuality == null && wasStuck) {
                        level = adaptive.onStuck()
                        store.saveSettledQuality(connectivity.isActiveNetworkMetered, level)
                    }
                    closeAsync(session, kadb)
                    turn?.release()
                    turn = null
                    if (SystemClock.elapsedRealtime() < restartingUntil) {
                        link = Link.Connecting("The TV is restarting. This takes about two minutes.")
                        delay(4000)
                        continue
                    }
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

    /** Another phone has the remote. Stay ready, and carry on as soon as that phone is done. */
    private suspend fun waitForTurn(id: String, first: InUse): PhoneLink.Turn? {
        forgetReports()
        latencyMs = null
        link = Link.Busy(first.by)
        while (true) {
            delay(3000)
            try { return PhoneLink.takeTurn(app, id, insist = false) } catch (e: InUse) { link = Link.Busy(e.by) }
        }
    }

    private fun rename(tv: Tv, name: String) {
        val named = tv.copy(name = name)
        save(named)
        if (current?.id == tv.id) current = named
    }

    /**
     * Lets the TV app turn debugging back on after a restart, update itself, and stay reachable however long nobody
     * connects. Android would only save some of this to disk later, and lose it if the TV restarted before that.
     */
    private fun letTvManageItself() {
        val k = kadb ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                k.shell("pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS; appops set ${app.packageName} REQUEST_INSTALL_PACKAGES allow; ${Lasting.commands(app.packageName)}; appops write-settings")
            }.onSuccess { if (it.exitCode != 0) Log.w(TAG, "TV app setup: ${it.allOutput}") }.onFailure { Log.w(TAG, "TV app setup failed", it) }
        }
    }

    private fun config(tv: Tv) = ScrcpySession.Config(mirror, level, sound, tv.display)

    /** Stays with a session, and the ones that replace it at another quality. Returns why it ended, or null when the settings changed. */
    private suspend fun hold(first: ScrcpySession, tv: Tv): Throwable? {
        var active = first
        adaptive.onChanged(level)
        while (true) {
            val wanted = select<Quality?> {
                active.ended.onAwait { null }
                levels.onReceive { it }
            } ?: return active.ended.await().takeIf { active.config == config(tv) }
            if (!mirror || wanted == level) continue
            Log.i(TAG, "Picture: $level to $wanted")
            if (sound != Sound.OFF) {
                // The TV lets only one listener capture its sound, so here the old session has to go first.
                level = wanted
                withContext(Dispatchers.IO) { active.close() }
                return null
            }
            val next = replace(active, wanted, tv)
            if (next != null) {
                val old = active
                active = next
                session = next
                level = wanted
                if (chosenQuality == null) store.saveSettledQuality(connectivity.isActiveNetworkMetered, wanted)
                viewModelScope.launch(Dispatchers.IO) { old.close() }
            }
            levels.tryReceive()
            adaptive.onChanged(level)
        }
    }

    /** Starts the new picture while the old session still carries every key press, so nothing is interrupted. */
    private suspend fun replace(old: ScrcpySession, wanted: Quality, tv: Tv): ScrcpySession? {
        val k = kadb ?: return null
        old.videoPaused = wanted < level
        val next = try {
            withContext(Dispatchers.IO) { ScrcpySession.start(k, ::serverAsset, config(tv).copy(quality = wanted), renderer, events) }
        } catch (e: IOException) {
            Log.w(TAG, "Could not change the picture", e)
            null
        }
        if (next != null && withTimeoutOrNull(8_000) { next.live.await() } == null) {
            withContext(Dispatchers.IO) { next.close() }
            old.videoPaused = false
            return null
        }
        old.videoPaused = false
        return next
    }

    private val events = object : ScrcpySession.Events {
        override fun onVideoSize(width: Int, height: Int) { videoSize = width to height }
        override fun onNotice(message: String) { notice = message }
        override fun onFrame(session: ScrcpySession, ptsUs: Long) {
            if (chosenQuality != null || session !== this@TvViewModel.session) return
            adaptive.onFrame(ptsUs, SystemClock.elapsedRealtime())?.let(levels::trySend)
        }
    }

    /** What is playing, and how loud. TVs without a recent TV app simply never say. */
    private suspend fun followReports() {
        val reports = kadb?.let { k -> runCatching { TvReports.open(k) }.getOrNull() } ?: return
        coroutineScope {
            this@TvViewModel.reports = reports
            val reader = launch { runCatching { reports.watch({ volume = it }, { playing = it }, { lastAwake = it; awake = it }, { front = it }) }.onFailure { Log.i(TAG, "Reports ended: $it") } }
            try { reader.join() } finally { if (this@TvViewModel.reports === reports) forgetReports(); withContext(NonCancellable) { runCatching { reports.close() } } }
        }
    }

    /**
     * Asks the TV for a sign of life every few seconds. A stuck connection can look open for a minute or longer, and
     * the picture just stands still, so without an answer it is closed here, which starts a fresh one.
     */
    private suspend fun measureLatency() {
        while (true) {
            val k = kadb
            // The question blocks until it is answered, so it must not hold up this check.
            val answer = viewModelScope.async(Dispatchers.IO) { k?.let { runCatching { ScrcpySession.ping(it) }.getOrNull() } }
            val answerMs = try {
                withTimeout(STUCK_MS) { answer.await() }
            } catch (_: TimeoutCancellationException) {
                Log.w(TAG, "The TV has not answered for $STUCK_MS ms")
                stuck = true
                withContext(NonCancellable) { runCatching { k?.close() } }
                return
            }
            if (chosenQuality == null) {
                (adaptive.limit(ceiling(connectivity.isActiveNetworkMetered)) ?: adaptive.onQuiet(SystemClock.elapsedRealtime(), answerMs?.toLong()))?.let(levels::trySend)
            }
            latencyMs = if (current?.link != null) PhoneLink.roundTripMs else answerMs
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
            if (timedOut) throw UserError("The TV did not allow this phone. Try again and choose Allow on the TV. If the TV shows no question, restart it first.")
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
            k, ::serverAsset, config, renderer, events,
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
        return connectivity.allNetworks.any { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    private fun online() = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    fun closeCheck() { checking?.cancel(); check = null }

    /** Tests each part of the way to the TV in turn, stopping at the first that fails. */
    fun runCheck() {
        val tv = current ?: return
        checking?.cancel()
        val names = listOf("This phone's internet", "Reaching the TV", "The TV's permission", "Remote and picture")
        var steps = names.map { CheckStep(it) }
        fun set(i: Int, state: CheckStep.State, detail: String? = null, fix: CheckStep.Fix? = null) {
            steps = steps.mapIndexed { n, s -> if (n == i) s.copy(state = state, detail = detail, fix = fix) else s }
            check = steps
        }
        checking = viewModelScope.launch {
            set(0, CheckStep.State.RUNNING)
            delay(350) // long enough to be read
            val atHome = tv.link == null
            if (!online() && !atHome) return@launch set(0, CheckStep.State.PROBLEM, "Your phone is offline. Turn on Wi-Fi or mobile data, then check again.", CheckStep.Fix.INTERNET)
            set(0, CheckStep.State.GOOD, if (!online()) "Not online, which is fine at home" else if (connectivity.isActiveNetworkMetered) "Online, on a metered network" else "Online")

            set(1, CheckStep.State.RUNNING)
            var debugging = true
            try {
                if (tv.link != null) {
                    debugging = PhoneLink.status(app, tv.link!!).debugging
                    // The first path is often a relay; a direct one can take over within a second or two.
                    if (PhoneLink.relayed == true) delay(1500)
                    val way = if (PhoneLink.relayed == true) "through a relay, because these networks do not allow a direct link" else "directly"
                    set(1, CheckStep.State.GOOD, "Connected $way" + (PhoneLink.roundTripMs?.let { ", $it ms" } ?: ""))
                } else withContext(Dispatchers.IO) {
                    val (host, _) = resolve(tv.host)
                    if (link !is Link.On) Socket().use { it.connect(InetSocketAddress(host, tv.port), 6000) }
                    delay(400) // the TV can mix up connections that follow each other too closely
                }
                if (tv.link == null) set(1, CheckStep.State.GOOD, "The TV answers at ${tv.host}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch when (e) {
                    is NotAllowed -> set(1, CheckStep.State.PROBLEM, "The TV is online, but your phone is no longer on its list. Remove this TV on the first screen, then add it again next to the TV.")
                    is ConnectException -> set(1, CheckStep.State.PROBLEM, "The TV is there, but Wireless debugging is off or moved to another port. Turn it on, then pair again.", CheckStep.Fix.PAIR)
                    is UserError -> set(1, CheckStep.State.PROBLEM, e.message)
                    else -> set(1, CheckStep.State.PROBLEM, "No answer. The TV may be unplugged, offline or in deep sleep. If someone is home, ask them to press a button on its own remote.")
                }
            }

            set(2, CheckStep.State.RUNNING)
            if (!debugging) return@launch set(2, CheckStep.State.PROBLEM, "Wireless debugging is off on the TV. It needs Wi-Fi: turn it on there, then pair with a code.", CheckStep.Fix.PAIR)
            if (link !is Link.On && link !is Link.Busy) connect()
            val outcome = withTimeoutOrNull(60_000) { snapshotFlow { link }.first { it is Link.On || it is Link.Failed || it is Link.Busy } }
            if (outcome is Link.Busy) {
                set(2, CheckStep.State.GOOD, "This phone may control the TV")
                return@launch set(3, CheckStep.State.PROBLEM, "Nothing is wrong. ${outcome.by} has the remote right now. Close this and tap Take over, or wait until that phone is done.")
            }
            if (outcome !is Link.On) {
                val failed = outcome as? Link.Failed
                return@launch set(2, CheckStep.State.PROBLEM, failed?.message ?: "The TV did not say yes in time. Look for a question on its screen.", if (failed?.canPair == true) CheckStep.Fix.PAIR else null)
            }
            set(2, CheckStep.State.GOOD, "This phone may control the TV")

            set(3, CheckStep.State.RUNNING)
            if (!mirror) return@launch set(3, CheckStep.State.GOOD, "The remote works. The picture is switched off in Picture and sound.")
            val seen = withTimeoutOrNull(15_000) { snapshotFlow { hasPicture }.first { it } }
            if (seen == null) set(3, CheckStep.State.PROBLEM, "The remote works, but no picture arrived. The TV may be asleep: hold the power button to wake it.")
            else set(3, CheckStep.State.GOOD, "Everything works. Picture quality: ${level.label.lowercase()}")
        }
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
        private val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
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
        private const val RESTART_MS = 300_000L
        private const val GOING_DOWN_MS = 25_000L
        private const val STUCK_MS = 12_000L
        private const val STABLE_NANOS = 30_000_000_000L
    }
}
