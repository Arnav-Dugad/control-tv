package com.controltv.remote.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.controltv.remote.security.EncryptedKeyStore
import computer.iroh.BiStream
import computer.iroh.Endpoint
import computer.iroh.EndpointOptions
import computer.iroh.IrohAndroid
import computer.iroh.RelayConfig
import computer.iroh.RelayMap
import computer.iroh.RelayMode
import computer.iroh.SecretKey
import computer.iroh.presetN0
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import kotlin.system.measureNanoTime

/** What a phone may ask a TV for. The first byte of every stream. */
internal object Ask {
    const val PAIR: Byte = 'P'.code.toByte()
    const val STATUS: Byte = 'S'.code.toByte()
    /** Bytes to and from the TV's own debugging service. */
    const val DEBUGGING: Byte = 'T'.code.toByte()
    /** Bytes to and from the TV's "pair with a code" service. */
    const val DEBUG_PAIRING: Byte = 'Q'.code.toByte()
    /** The same, on the port that follows as two bytes. */
    const val DEBUG_PAIRING_AT: Byte = 'R'.code.toByte()

    /** The right to use the remote: then [YES] to take it from whoever has it, or [NO] to only have it when it is free. */
    const val TURN: Byte = 'C'.code.toByte()

    /** Not a question; the TV simply ends the stream, which shows that it is there. */
    const val NOTHING: Byte = 0

    const val YES: Byte = 1
    const val NO: Byte = 0
}

/**
 * This device's end of the private link. Devices are addressed by public key, so whoever answers is proven to hold
 * the matching private key, and everything between them is end-to-end encrypted, relayed or not.
 */
object LinkNode {
    const val UNNAMED = "Unnamed"
    val PROTOCOL = "control-tv/1".toByteArray()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var endpoint: Endpoint? = null

    suspend fun get(context: Context): Endpoint = lock.withLock {
        endpoint?.takeIf { !it.isClosed() }?.let { return it }
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            IrohAndroid.installAndroidContext(app)
            val relays = RelayMode.defaultMode().relayMap()
            // Measuring takes a moment, so start with the one that was quickest last time and check it afterwards.
            val prefs = app.getSharedPreferences("link", Context.MODE_PRIVATE)
            val saved = prefs.getString("relay", null)?.let { url -> relays.urls().firstOrNull { it == url } }
            val nearest = saved?.let(relays::get) ?: nearest(relays)?.also { best -> prefs.edit { putString("relay", best.url) } }
            Endpoint.bind(
                EndpointOptions(
                    preset = presetN0(), secretKey = secretKey(app), alpns = listOf(PROTOCOL),
                    relayMode = nearest?.let { RelayMode.custom(RelayMap.empty().apply { insert(it) }) },
                )
            ).also {
                if (endpoint == null) followNetwork(app)
                endpoint = it
                scope.launch { keepRelay(it, relays, nearest?.url, checked = saved == null) { url -> prefs.edit { putString("relay", url) } } }
            }
        }
    }

    /**
     * The library's own choice can land on another continent, which makes every button press feel slow whenever
     * the devices cannot connect directly. So time a connection to each public relay and take the quickest, staying
     * with [current] unless another is clearly better.
     */
    private suspend fun nearest(relays: RelayMap, current: String? = null): RelayConfig? = coroutineScope {
        relays.urls().map { url ->
            async {
                val host = URI(url).host.trimEnd('.')
                val best = runCatching {
                    val address = InetSocketAddress(InetAddress.getByName(host), 443)
                    (1..3).minOf { measureNanoTime { Socket().use { it.connect(address, 3000) } } }
                }.getOrNull()
                best?.let { url to it }
            }
        }.awaitAll().filterNotNull().minByOrNull { (url, time) -> if (url == current) time * 7 / 10 else time }?.also { Log.i("LinkNode", "Nearest relay ${it.first} at ${it.second / 1_000_000} ms") }
            ?.let { relays.get(it.first) }
    }

    /**
     * A TV often starts this before its Wi-Fi is up, when nothing can be measured, so choose again once it is.
     * If the chosen relay later goes away while others answer, allow all of them rather than becoming unreachable.
     */
    private suspend fun keepRelay(endpoint: Endpoint, relays: RelayMap, current: String?, checked: Boolean, onChosen: (String) -> Unit) {
        var chosen = current != null && checked
        var misses = 0
        while (!endpoint.isClosed()) {
            delay(if (chosen) 20_000 else 5_000)
            if (!chosen) {
                val best = nearest(relays, current) ?: continue
                chosen = true
                onChosen(best.url)
                if (best.url == current) continue
                runCatching { endpoint.insertRelay(best) }
                relays.urls().filter { it != best.url }.forEach { runCatching { endpoint.removeRelay(it) } }
            } else {
                misses = if (endpoint.homeRelayStatus().any { it.isConnected }) 0 else misses + 1
                if (misses < 3) continue
                misses = 0
                if (nearest(relays) == null) continue // this device is offline, not the relay
                Log.w("LinkNode", "The nearest relay is not answering, using all of them")
                relays.urls().mapNotNull(relays::get).forEach { runCatching { endpoint.insertRelay(it) } }
                return
            }
        }
    }

    /** True when phones cannot reach this device although its internet works. */
    suspend fun isStuck(): Boolean {
        val online = endpoint?.let { e -> runCatching { !e.isClosed() && e.homeRelayStatus().any { it.isConnected } }.getOrDefault(false) } ?: false
        return !online && nearest(RelayMode.defaultMode().relayMap()) != null
    }

    private fun secretKey(app: Context): ByteArray {
        val store = EncryptedKeyStore(app, "link_identity")
        return store.readPrivateKeyPem() ?: SecretKey.generate().toBytes().also(store::writePrivateKeyPemAtomic)
    }

    /** Android does not tell native code when Wi-Fi or mobile data changes. */
    private fun followNetwork(app: Context) =
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
        })

    fun refresh() { PhoneLink.doubt(); scope.launch { runCatching { endpoint?.networkChange() } } }

    fun deviceName(context: Context): String =
        cleanName(Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL)

    /** Names come from the other device, so keep them short and printable before showing them. */
    fun cleanName(name: String) = name.filter { !it.isISOControl() && it.category != CharCategory.FORMAT }.trim().take(40).ifEmpty { UNNAMED }
}

internal suspend fun BiStream.writeName(name: String) {
    val bytes = name.toByteArray()
    send().writeAll(byteArrayOf(bytes.size.toByte()) + bytes)
}

internal suspend fun BiStream.readName(): String {
    val size = recv().readExact(1u)[0].toInt() and 0xFF
    return LinkNode.cleanName(if (size == 0) "" else String(recv().readExact(size.toUInt())))
}

/** Copies both ways until either side is done, then closes both. */
internal suspend fun BiStream.joinTo(socket: Socket) = coroutineScope {
    socket.tcpNoDelay = true
    val up = async(Dispatchers.IO) {
        runCatching {
            val input = socket.getInputStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                send().writeAll(buffer.copyOf(n))
            }
            send().finish()
        }
        socket.close()
    }
    val down = async(Dispatchers.IO) {
        runCatching {
            val output = socket.getOutputStream()
            while (true) {
                val bytes = recv().read((64 * 1024).toUInt())
                if (bytes.isEmpty()) break
                output.write(bytes)
            }
        }
        runCatching { socket.close() }
        runCatching { recv().stop(0u) }
    }
    up.await(); down.await()
}

/** Native errors are not IOExceptions; the rest of the app expects them to be. */
internal suspend fun <T> linkErrors(block: suspend () -> T): T = try {
    block()
} catch (e: computer.iroh.IrohException) {
    throw IOException(e.message() ?: "Link failed", e)
}
