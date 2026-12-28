package com.controltv.remote.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import computer.iroh.BiStream
import computer.iroh.Connection
import computer.iroh.EndpointAddr
import computer.iroh.EndpointId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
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
data class TvStatus(val debugging: Boolean, val selfManaged: Boolean, val name: String?)

/** The TV said no, or its app no longer knows this phone. */
class NotAllowed : IOException("The TV did not allow this phone")

/** The phone's side of the link to TVs running this app. */
object PhoneLink {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var current: Pair<String, Connection>? = null

    /** True when traffic currently passes through a relay instead of going straight to the TV. */
    val relayed: Boolean? get() = path()?.isRelay

    /** Network round trip to the TV. */
    val roundTripMs: Int? get() = path()?.rttMs?.toInt()

    private fun path() = current?.second?.let { c -> runCatching { c.paths().firstOrNull { it.isSelected } }.getOrNull() }

    fun validId(text: String) = text.trim().lowercase().takeIf { it.length == 64 && runCatching { EndpointId.fromString(it) }.isSuccess }

    private suspend fun connection(context: Context, tv: String, addresses: List<String> = emptyList()): Connection = lock.withLock {
        current?.let { (id, c) -> if (id == tv && c.closeReason() == null) return c else c.runCatching { close(0, ByteArray(0)) } }
        val fresh: Connection = try {
            withTimeout(20_000) {
                LinkNode.get(context).connect(EndpointAddr(EndpointId.fromString(tv), null, addresses), LinkNode.PROTOCOL)
            }
        } catch (_: TimeoutCancellationException) {
            throw SocketTimeoutException("No answer from the TV")
        }
        // Little may queue up on a slow network, so the picture stays close to live.
        fresh.setReceiveWindow(RECEIVE_WINDOW)
        current = tv to fresh
        return fresh
    }

    fun drop() {
        val c = current?.second ?: return
        current = null
        scope.launch { runCatching { c.close(0, ByteArray(0)) } }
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
        TvStatus(json.getBoolean("debugging"), json.getBoolean("selfManaged"), json.optString("name").ifEmpty { null }?.let(LinkNode::cleanName))
    }

    /**
     * A port on this phone that leads to the TV's debugging service. Other apps on this phone could reach it too,
     * but the debugging service itself still demands this app's private key.
     */
    class Tunnel(private val context: Context, private val tv: String, private vararg val ask: Byte) : Closeable {
        private val prepared = AtomicReference<BiStream?>()
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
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
            s.send().writeAll(ask)
            return s.takeIf { it.recv().readExact(1u)[0] == Ask.YES }
        }

        /** Gives the TV time to find the service before anything with a time limit connects. */
        suspend fun prepare(): Boolean = linkErrors {
            val s = withTimeoutOrNull(60_000) { open() }
            prepared.set(s)
            s != null
        }

        override fun close() = server.close()
    }

    /** TVs on this network whose Control TV screen is open right now. */
    fun nearby(context: Context) = callbackFlow {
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
        nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    const val SERVICE = "_controltv._tcp"
    private const val RECEIVE_WINDOW: ULong = 786_432uL
}
