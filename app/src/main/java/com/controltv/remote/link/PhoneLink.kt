package com.controltv.remote.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import androidx.core.content.edit
import computer.iroh.BiStream
import computer.iroh.Connection
import computer.iroh.Endpoint
import computer.iroh.EndpointAddr
import computer.iroh.EndpointId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference

data class NearbyTv(val id: String, val name: String, val addresses: List<String>)
/** [lasting]: nothing on the TV will switch this app or a phone's permission off after a time without use. */
data class TvStatus(val debugging: Boolean, val selfManaged: Boolean, val lasting: Boolean, val name: String?)

/** The TV said no, or its app no longer knows this phone. */
class NotAllowed : IOException("The TV did not allow this phone")

/** Another phone has the remote right now. */
class InUse(val by: String) : IOException("$by is using the TV")

/** The phone's side of the link to TVs running this app. */
object PhoneLink {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var current: Pair<String, Connection>? = null
    @Volatile private var answeredAt = 0L

    /** True when traffic currently passes through a relay instead of going straight to the TV. */
    val relayed: Boolean? get() = path()?.isRelay

    /** Network round trip to the TV. */
    val roundTripMs: Int? get() = path()?.rttMs?.toInt()

    private fun path() = current?.second?.let { c -> runCatching { c.paths().firstOrNull { it.isSelected } }.getOrNull() }

    fun validId(text: String) = text.trim().lowercase().takeIf { it.length == 64 && runCatching { EndpointId.fromString(it) }.isSuccess }

    /** The code on the TV's screen is a link that opens this app, so the phone's own camera app can read it too. */
    fun codeFor(id: String) = CODE + id
    fun idFromCode(text: String) = text.trim().takeIf { it.startsWith(CODE) }?.let { validId(it.removePrefix(CODE)) }

    private suspend fun connection(context: Context, tv: String, addresses: List<String> = emptyList()): Connection = lock.withLock {
        current?.let { (id, c) ->
            if (id == tv && c.closeReason() == null && answers(c)) return c
            current = null
            c.runCatching { close(0, ByteArray(0)) }
        }
        val id = EndpointId.fromString(tv)
        val endpoint = LinkNode.get(context)
        // Where the TV was last time is usually right, and saves looking it up. If not, it is looked up after all.
        val places = context.getSharedPreferences("places", Context.MODE_PRIVATE)
        val known = places.getStringSet(tv, null)?.takeIf { addresses.isEmpty() }?.let { all ->
            val (relays, direct) = all.partition { it.startsWith("https://") }
            runCatching { withTimeoutOrNull(5_000) { endpoint.connect(EndpointAddr(id, relays.firstOrNull(), direct), LinkNode.PROTOCOL) } }.getOrNull()
        }
        val fresh: Connection = known ?: search(context, endpoint, id, addresses)
        scope.launch {
            delay(3000) // by then it is known whether a direct way exists
            val place = runCatching { endpoint.remoteAddr(id) }.getOrNull() ?: return@launch
            places.edit { putStringSet(tv, (listOfNotNull(place.relayUrl()) + place.directAddresses()).toSet()) }
        }
        // Little may queue up on a slow network, so the picture stays close to live.
        fresh.setReceiveWindow(RECEIVE_WINDOW)
        answeredAt = SystemClock.elapsedRealtime()
        current = tv to fresh
        return fresh
    }

    /**
     * Looks the TV up on the internet and on this Wi-Fi at the same time. The second needs nothing but the home
     * network, so at home the remote also works while the internet, or the public lookup and relay services, are down.
     */
    private suspend fun search(context: Context, endpoint: Endpoint, id: EndpointId, addresses: List<String>): Connection {
        var failure: Throwable? = null
        val found = channelFlow {
            launch {
                val result = runCatching { withTimeout(20_000) { endpoint.connect(EndpointAddr(id, null, addresses), LinkNode.PROTOCOL) } }
                send(result)
            }
            if (addresses.isEmpty()) launch {
                val home = withTimeoutOrNull(10_000) { discover(context, HOME_SERVICE).mapNotNull { all -> all.firstOrNull { it.id == id.toString() } }.firstOrNull() } ?: return@launch
                send(runCatching { withTimeout(8_000) { endpoint.connect(EndpointAddr(id, null, home.addresses), LinkNode.PROTOCOL) } })
            }
        }.mapNotNull { result -> result.getOrElse { failure = it; null } }.firstOrNull()
        if (found != null) return found
        throw failure?.takeIf { it !is TimeoutCancellationException } ?: SocketTimeoutException("No answer from the TV")
    }

    /** A link can be dead for a while before anyone notices, for example after changing networks. */
    private suspend fun answers(c: Connection): Boolean {
        if (SystemClock.elapsedRealtime() - answeredAt < TRUST_MS) return true
        val alive = runCatching {
            withTimeoutOrNull(2_500) {
                val s = c.openBi()
                s.send().writeAll(byteArrayOf(Ask.NOTHING))
                s.send().finish()
                s.recv().readToEnd(16u)
            } != null
        }.getOrDefault(false)
        if (alive) answeredAt = SystemClock.elapsedRealtime()
        return alive
    }

    /** The network changed, so do not take the link for granted. */
    internal fun doubt() { answeredAt = -TRUST_MS }

    /** Builds the link ahead of time, so that it is ready when the TV is chosen. */
    fun warm(context: Context, tv: String) {
        scope.launch { runCatching { connection(context.applicationContext, tv) } }
    }

    fun drop() {
        val c = current?.second ?: return
        current = null
        scope.launch { delay(300); runCatching { c.close(0, ByteArray(0)) } } // lets a last goodbye through
    }

    /** Shows [onCode] the number to compare, waits for the answer on the TV, and returns the TV's name. */
    suspend fun pair(context: Context, tv: NearbyTv, onCode: (String) -> Unit): String = linkErrors {
        val me = LinkNode.get(context).id().toBytes()
        val c = connection(context, tv.id, tv.addresses)
        val them = c.remoteId().toBytes()
        val s = c.openBi()
        s.send().writeAll(byteArrayOf(Ask.PAIR))
        s.writeName(LinkNode.deviceName(context))
        if (s.recv().readExact(1u)[0] != Ask.YES) throw NotAllowed()
        val commitment = s.recv().readExact(PairingCode.COMMITMENT.toUInt())
        val mine = PairingCode.nonce()
        s.send().writeAll(mine)
        val theirs = s.recv().readExact(PairingCode.NONCE.toUInt())
        if (!PairingCode.matches(commitment, them, me, theirs)) throw IOException("The TV's answer could not be verified")
        onCode(PairingCode.code(them, me, mine, theirs))
        val answer = try { withTimeout(120_000) { s.recv().readExact(1u) } } catch (_: TimeoutCancellationException) { throw NotAllowed() }
        if (answer[0] != Ask.YES) throw NotAllowed()
        s.readName()
    }

    suspend fun status(context: Context, tv: String): TvStatus = linkErrors {
        val s = connection(context, tv).openBi()
        s.send().writeAll(byteArrayOf(Ask.STATUS))
        if (s.recv().readExact(1u)[0] != Ask.YES) throw NotAllowed()
        val json = JSONObject(String(s.recv().readToEnd(4096u)))
        TvStatus(json.getBoolean("debugging"), json.getBoolean("selfManaged"), json.optBoolean("lasting"), json.optString("name").ifEmpty { null }?.let(LinkNode::cleanName))
    }

    /** Holds the remote. Only one phone at a time does; the TV app keeps track. */
    class Turn internal constructor(private val stream: BiStream) {
        /** Waits until another phone takes over and returns its name, or null when the link itself ended. */
        suspend fun lostTo(): String? = runCatching { stream.recv().readExact(1u); stream.readName() }.getOrNull()
        /** Hands the remote back, so that another phone can have it at once. */
        fun release() { scope.launch { runCatching { stream.send().finish() } } }
    }

    /** Null when the TV app is too old to keep track. Throws [InUse] when another phone has it and this one does not [insist]. */
    suspend fun takeTurn(context: Context, tv: String, insist: Boolean): Turn? = linkErrors {
        val s = connection(context, tv).openBi()
        s.send().writeAll(byteArrayOf(Ask.TURN, if (insist) Ask.YES else Ask.NO))
        when (runCatching { s.recv().readExact(1u)[0] }.getOrNull()) {
            Ask.YES -> Turn(s)
            Ask.NO -> throw InUse(s.readName())
            else -> null
        }
    }

    /**
     * A port on this phone that leads to the TV's debugging service. Other apps on this phone could reach it too,
     * but the debugging service itself still demands this app's private key.
     */
    class Tunnel(private val context: Context, private val tv: String, private vararg val ask: Byte) : Closeable {
        private val prepared = AtomicReference<BiStream?>()
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        @Volatile private var closed = false
        val port: Int get() = server.localPort

        init {
            scope.launch {
                while (true) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    launch {
                        socket.use {
                            runCatching {
                                (prepared.getAndSet(null) ?: open())?.joinTo(it)
                            }
                        }
                    }
                }
            }
        }

        /** Null when the TV app answers, but finds no such service on the TV. */
        private suspend fun open(): BiStream? {
            val s = connection(context, tv).openBi()
            var usable = false
            try {
                s.send().writeAll(ask)
                usable = s.recv().readExact(1u)[0] == Ask.YES
            } finally { if (!usable) end(s) }
            return s.takeIf { usable }
        }

        /** Gives the TV time to find the service before anything with a time limit connects. */
        suspend fun prepare(): Boolean = linkErrors {
            val s = withTimeoutOrNull(60_000) { open() }
            prepared.set(s)
            if (closed) prepared.getAndSet(null)?.let(::end)
            s != null
        }

        /** Otherwise the TV would keep its side open, waiting for this phone to say something. */
        private fun end(s: BiStream) { scope.launch { runCatching { s.send().finish() }; runCatching { s.recv().stop(0u) } } }

        override fun close() {
            closed = true
            server.close()
            prepared.getAndSet(null)?.let(::end)
        }
    }

    /** TVs on this network whose Control TV screen is open right now. */
    fun nearby(context: Context) = discover(context, SERVICE)

    private fun discover(context: Context, type: String) = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val found = LinkedHashMap<String, NearbyTv>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val id = info.attributes["id"]?.let { validId(String(it)) } ?: return
                        val name = LinkNode.cleanName(info.attributes["name"]?.let(::String) ?: info.serviceName)
                        val addresses = info.hostAddresses.filterIsInstance<Inet4Address>().map { "${it.hostAddress}:${info.port}" }
                        synchronized(found) { found[info.serviceName] = NearbyTv(id, name, addresses); trySend(found.values.distinctBy { it.id }) }
                    }
                    override fun onResolveFailed(info: NsdServiceInfo, error: Int) = Unit
                })
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                synchronized(found) { found.remove(service.serviceName); trySend(found.values.distinctBy { it.id }) }
            }
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    private const val CODE = "controltv://tv/"
    /** Announced while the TV shows its Control TV screen, for pairing. */
    const val SERVICE = "_controltv._tcp"
    /** Announced all the time, for phones that are already paired. */
    const val HOME_SERVICE = "_controltv-home._tcp"
    private const val TRUST_MS = 8_000L
    private const val RECEIVE_WINDOW: ULong = 786_432uL
}
