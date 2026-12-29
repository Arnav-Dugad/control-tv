package com.controltv.remote.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.controltv.remote.R
import com.controltv.remote.Updater
import com.controltv.remote.link.Ask
import com.controltv.remote.link.LinkNode
import com.controltv.remote.link.PairingCode
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.link.joinTo
import com.controltv.remote.link.readName
import com.controltv.remote.link.writeName
import computer.iroh.BiStream
import computer.iroh.Connection
import computer.iroh.Endpoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class PairRequest(val phone: String, val code: String, val answer: CompletableDeferred<Boolean>)

/** The phone that has the remote. [over] completes with the name of the phone that took it, or empty if it was this one again. */
class Turn(val phone: String, val name: String, val over: CompletableDeferred<String> = CompletableDeferred())

/** What the TV's screen shows, and the phones it trusts. */
object TvState {
    val request = MutableStateFlow<PairRequest?>(null)
    val phones = MutableStateFlow<Map<String, String>>(emptyMap())
    val problem = MutableStateFlow<String?>(null)
    val turn = MutableStateFlow<Turn?>(null)
    /** Pairing only works while someone can see the TV's Control TV screen. */
    @Volatile var screenOpen = false
    internal val connections = ConcurrentHashMap<String, MutableSet<Connection>>()

    private fun prefs(context: Context) = context.getSharedPreferences("phones", Context.MODE_PRIVATE)
    fun load(context: Context) {
        val json = JSONObject(prefs(context).getString("allowed", "{}")!!)
        phones.value = json.keys().asSequence().associateWith(json::getString)
    }

    @Synchronized fun allow(context: Context, id: String, name: String) = store(context, phones.value + (id to name))

    @Synchronized fun remove(context: Context, id: String) {
        store(context, phones.value - id)
        connections.remove(id)?.forEach { it.runCatching { close(1, "removed".toByteArray()) } }
    }

    private fun store(context: Context, value: Map<String, String>) {
        phones.value = value
        prefs(context).edit { putString("allowed", JSONObject(value).toString()) }
    }
}

/** Keeps the TV reachable for the phones it trusts, and hands them its own debugging service. */
class TvService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ports by lazy { DebuggingPorts(this) }
    private val sessions = AtomicInteger()
    private val tunnels = ConcurrentHashMap<Socket, String>()
    private var announcement: NsdManager.RegistrationListener? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Phone link", NotificationManager.IMPORTANCE_MIN))
        startForeground(
            1, Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_tv).setContentTitle("Ready for your phone").build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        // Stay reachable while the screen is off, so a phone can wake the TV.
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "controltv:link").apply { acquire() }
        TvState.load(this)
        Lasting.apply(this)
        scope.launch { listen() }
        scope.launch { restartIfStuck() }
        scope.launch {
            while (isActive) {
                delay(UPDATE_EVERY_MS)
                Updater.updateUnattended(this@TvService) { sessions.get() == 0 }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        announce(null)
        wakeLock?.release()
        super.onDestroy()
    }

    /** Nobody may be near the TV to help, so if the link stays down while the internet works, start afresh. */
    private suspend fun restartIfStuck() {
        val prefs = getSharedPreferences("service", MODE_PRIVATE)
        var stuck = 0
        while (true) {
            delay(30_000)
            stuck = if (LinkNode.isStuck()) stuck + 1 else 0
            val sinceLast = System.currentTimeMillis() - prefs.getLong("restarted", 0)
            if (stuck < 3 || TvState.screenOpen || sessions.get() > 0 || sinceLast in 0..RESTART_SPACING_MS) continue
            Log.w(TAG, "The link is stuck, restarting")
            prefs.edit(commit = true) { putLong("restarted", System.currentTimeMillis()) }
            Process.killProcess(Process.myPid()) // Android starts the service again
        }
    }

    private suspend fun listen() {
        while (scope.isActive) {
            try {
                val endpoint = LinkNode.get(this)
                TvState.problem.value = null
                announce(endpoint)
                while (true) {
                    val incoming = endpoint.acceptNext() ?: break
                    scope.launch {
                        try {
                            val connection = withTimeoutOrNull(15_000) { incoming.accept().connect() } ?: return@launch
                            serve(connection)
                        } catch (e: Exception) {
                            Log.i(TAG, "Link ended: ${e.message}")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Link is down", e)
                TvState.problem.value = "No connection. Check the TV's internet."
            }
            delay(5000)
        }
    }

    /** Lets phones at home find this TV without the internet. Whoever answers still has to prove that it is this TV. */
    private fun announce(endpoint: Endpoint?) {
        val nsd = getSystemService(NsdManager::class.java)
        announcement?.let { runCatching { nsd.unregisterService(it) } }
        announcement = null
        val id = endpoint?.id()?.toString() ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Control TV ${id.take(6)}"
            serviceType = PhoneLink.HOME_SERVICE
            port = endpoint.boundSockets().firstOrNull { !it.startsWith("[") }?.substringAfterLast(':')?.toIntOrNull() ?: return
            setAttribute("id", id)
        }
        announcement = Announcement().also { runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, it) } }
    }

    private suspend fun serve(connection: Connection) {
        val phone = connection.remoteId().toString()
        if (phone !in TvState.phones.value) {
            // A stranger gets one thing: a chance to be approved by whoever is looking at the TV.
            val stream = withTimeoutOrNull(15_000) { connection.acceptBi() }
            val paired = stream != null && stream.recv().readExact(1u)[0] == Ask.PAIR && pair(connection, phone, stream)
            if (!paired) {
                stream?.send()?.runCatching { writeAll(byteArrayOf(Ask.NO)); finish() }
                delay(1000) // let the answer arrive
                connection.close(1, "not allowed".toByteArray())
                return
            }
        }
        val mine = TvState.connections.getOrPut(phone) { ConcurrentHashMap.newKeySet() }.also { it += connection }
        try {
            while (phone in TvState.phones.value) {
                val stream = connection.acceptBi()
                scope.launch { runCatching { answer(connection, phone, stream) } }
            }
        } finally {
            mine -= connection
        }
    }

    private suspend fun answer(connection: Connection, phone: String, stream: BiStream) {
        when (stream.recv().readExact(1u)[0]) {
            Ask.PAIR -> if (!pair(connection, phone, stream)) { stream.send().writeAll(byteArrayOf(Ask.NO)); stream.send().finish() }
            Ask.STATUS -> {
                Lasting.apply(this)
                val status = JSONObject().put("debugging", ports.debugging() != null).put("selfManaged", ports.selfManaged && packageManager.canRequestPackageInstalls())
                    .put("lasting", Lasting.isSet(this)).put("name", LinkNode.deviceName(this))
                stream.send().writeAll(byteArrayOf(Ask.YES) + status.toString().toByteArray())
                stream.send().finish()
            }
            Ask.TURN -> turn(phone, stream, insist = stream.recv().readExact(1u)[0] == Ask.YES)
            Ask.DEBUGGING -> tunnel(stream, ports.connectDebugging(), phone)
            Ask.DEBUG_PAIRING -> tunnel(stream, ports.connectPairing())
            Ask.DEBUG_PAIRING_AT -> tunnel(stream, ports.connectTyped(stream.recv().readExact(2u).fold(0) { n, b -> (n shl 8) or (b.toInt() and 0xFF) }))
            else -> stream.send().finish()
        }
    }

    /**
     * One phone at a time has the remote, for as long as it keeps this stream open. Another one that asks hears who has
     * it, and may then take it. The phone that loses it is told by whom, and its connections to the TV are closed.
     */
    private suspend fun turn(phone: String, stream: BiStream, insist: Boolean) {
        val mine = Turn(phone, TvState.phones.value[phone] ?: return)
        val before = TvState.turn.getAndUpdate { if (it == null || it.phone == phone || insist) mine else it }
        if (before != null && before.phone != phone) {
            if (!insist) {
                stream.send().writeAll(byteArrayOf(Ask.NO))
                stream.writeName(before.name)
                return stream.send().finish()
            }
            val old = tunnels.filterValues { it == before.phone }.keys
            scope.launch { delay(1000); old.forEach { runCatching { it.close() } } }
        }
        before?.over?.complete(if (before.phone == phone) "" else mine.name)
        var goodbye = false
        try {
            stream.send().writeAll(byteArrayOf(Ask.YES))
            coroutineScope {
                val ended = async { goodbye = runCatching { stream.recv().readToEnd(16u) }.isSuccess; "" }
                val next = select { mine.over.onAwait { it }; ended.onAwait { it } }
                if (next.isNotEmpty()) { stream.send().writeAll(byteArrayOf(Ask.NO)); stream.writeName(next) }
                stream.send().finish()
                ended.cancel()
            }
        } finally {
            // A phone that vanished without a word probably changed networks, so its place is kept for a moment.
            if (!goodbye && TvState.turn.value === mine) scope.launch { delay(TURN_KEPT_MS); TvState.turn.compareAndSet(mine, null) }
            else TvState.turn.compareAndSet(mine, null)
        }
    }

    private suspend fun tunnel(stream: BiStream, socket: Socket?, phone: String = "") {
        stream.send().writeAll(byteArrayOf(if (socket != null) Ask.YES else Ask.NO))
        if (socket == null) return stream.send().finish()
        sessions.incrementAndGet()
        tunnels[socket] = phone
        try { stream.joinTo(socket) } finally { tunnels -= socket; sessions.decrementAndGet() }
    }

    /** Both screens show a number made from both devices' keys; the person at the TV confirms they match. */
    private suspend fun pair(connection: Connection, phone: String, stream: BiStream): Boolean {
        val name = stream.readName()
        val me = LinkNode.get(this).id().toBytes()
        val them = connection.remoteId().toBytes()
        val mine = PairingCode.nonce()
        val answer = CompletableDeferred<Boolean>()
        if (!TvState.screenOpen || TvState.request.value != null) return false
        stream.send().writeAll(byteArrayOf(Ask.YES) + PairingCode.commit(me, them, mine))
        val theirs = withTimeoutOrNull(10_000) { stream.recv().readExact(PairingCode.NONCE.toUInt()) } ?: return false
        stream.send().writeAll(mine)
        val request = PairRequest(name, PairingCode.code(me, them, theirs, mine), answer)
        if (!TvState.request.compareAndSet(null, request)) return false
        val gone = scope.launch { runCatching { connection.closed() }; answer.complete(false) }
        val allowed = try { withTimeoutOrNull(110_000) { answer.await() } == true } finally { gone.cancel(); TvState.request.value = null }
        if (!allowed) return false
        TvState.allow(this, phone, name)
        stream.send().writeAll(byteArrayOf(Ask.YES))
        stream.writeName(LinkNode.deviceName(this))
        stream.send().finish()
        return true
    }

    companion object {
        private const val TAG = "TvService"
        private const val CHANNEL = "link"
        private const val TURN_KEPT_MS = 15_000L
        private const val RESTART_SPACING_MS = 3 * 60 * 1000L
        private const val UPDATE_EVERY_MS = 12 * 60 * 60 * 1000L

        fun isTv(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        fun start(context: Context) = context.startForegroundService(Intent(context, TvService::class.java))
    }
}

internal class Announcement : NsdManager.RegistrationListener {
    override fun onServiceRegistered(info: NsdServiceInfo) = Unit
    override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
    override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
    override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
}

/**
 * Android quietly withdraws things nobody has used for a while: a phone's permission to debug after 7 days, and an app
 * after a few months. After a long holiday the TV would then be out of reach, so both are switched off for this app.
 */
object Lasting {
    private const val DEBUGGING_EXPIRY = "adb_allowed_connection_time"
    const val PHONE_PERMISSION = "settings put global $DEBUGGING_EXPIRY 0"

    /** What the phone runs on the TV, because the TV app may not do these itself. */
    fun commands(app: String) =
        "$PHONE_PERMISSION; appops set $app AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore; cmd deviceidle whitelist +$app >/dev/null"

    /** Again every time, in case a system update put it back. */
    fun apply(context: Context) {
        if (!DebuggingPorts(context).selfManaged) return
        runCatching { if (!phonesStay(context)) Settings.Global.putLong(context.contentResolver, DEBUGGING_EXPIRY, 0) }
            .onFailure { Log.w("Lasting", "Could not keep phones allowed", it) }
    }

    fun isSet(context: Context) = phonesStay(context) && context.packageManager.isAutoRevokeWhitelisted &&
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    private fun phonesStay(context: Context) = runCatching { Settings.Global.getLong(context.contentResolver, DEBUGGING_EXPIRY, -1) }.getOrDefault(-1) == 0L
}

/** Brings the link back after the TV restarts or the app updates itself. */
class TvStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        TvState.load(context)
        if (TvService.isTv(context) && TvState.phones.value.isNotEmpty()) TvService.start(context)
    }
}
