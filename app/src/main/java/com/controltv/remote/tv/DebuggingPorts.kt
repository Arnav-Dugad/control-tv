package com.controltv.remote.tv

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Finds the ports of this TV's own debugging service, which change every time it starts. */
class DebuggingPorts(private val context: Context) {
    @Volatile private var known: Int? = null

    /** Once a phone has granted this, the TV can turn Wireless debugging back on by itself after a restart. */
    val selfManaged get() = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    suspend fun debugging(): Int? {
        known?.let { if (isOpen(it)) return it }
        val port = 5555.takeIf { isOpen(it) } ?: (if (wirelessOn()) find(CONNECT, 2500) else null) ?: turnOn()
        known = port
        return port
    }

    /**
     * The debugging service mixes up two connections made within a few milliseconds and drops both, so never test a
     * port right before using it.
     */
    suspend fun connectDebugging(): Socket? =
        known?.let { connect(it) } ?: debugging()?.let { delay(SETTLE_MS); connect(it) }

    /** Works only while the TV shows a pairing code. */
    suspend fun connectPairing(): Socket? = find(PAIRING, 3000)?.let { delay(SETTLE_MS); connect(it) }

    /** The port someone read off the TV's screen. Only ports Android could have picked for this, and only while it is on. */
    suspend fun connectTyped(port: Int): Socket? = if (port in PORTS && wirelessOn()) connect(port) else null

    private suspend fun connect(port: Int): Socket? = withContext(Dispatchers.IO) {
        val socket = Socket()
        try {
            socket.apply { connect(InetSocketAddress(LOOPBACK, port), 3000) }
        } catch (_: IOException) {
            socket.close()
            null
        }
    }

    private fun wirelessOn() = runCatching { Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1 }.getOrDefault(true)

    /** Some TVs, such as Sony's, do not announce these services, so look for them directly as well. */
    private suspend fun find(type: String, announcedWithinMs: Long): Int? = coroutineScope {
        val searches = listOf(async { advertised(type, announcedWithinMs) }, async { searched(type) })
        channelFlow { searches.forEach { launch { send(it.await()) } } }.firstOrNull { it != null }.also { searches.forEach { it.cancel() } }
    }

    /** Linux gives services odd ports unless it runs out, so those come first. */
    private suspend fun searched(type: String): Int? {
        val started = System.nanoTime()
        for (ports in PORTS.partition { it % 2 == 1 }.toList()) {
            val found = coroutineScope {
                val used = ports.chunked(ports.size / SEARCHERS + 1).map { async(Dispatchers.IO) { portsInUse(it) } }.awaitAll().flatten()
                used.map { async(Dispatchers.IO) { it.takeIf { speaks(it, type) } } }.awaitAll().firstNotNullOfOrNull { it }
            }
            Log.i("DebuggingPorts", "Searched $type for ${(System.nanoTime() - started) / 1_000_000} ms: ${if (found != null) "found" else "not found"}")
            if (found != null) return found
        }
        return null
    }

    /**
     * Android passes every connection attempt through a system service, so trying thousands takes many seconds.
     * Asking for a port is instant, and it is refused when something on this TV already uses it.
     */
    private fun CoroutineScope.portsInUse(ports: List<Int>): List<Int> {
        val anywhere = InetAddress.getByName("::")
        return ports.filter { port ->
            ensureActive()
            val socket = Os.socket(OsConstants.AF_INET6, OsConstants.SOCK_STREAM, 0)
            try {
                Os.bind(socket, anywhere, port)
                false
            } catch (e: ErrnoException) {
                e.errno == OsConstants.EADDRINUSE
            } finally {
                Os.close(socket)
            }
        }
    }

    /** Debugging answers its own greeting by asking for encryption; pairing is encrypted at once, with a certificate named Adb. */
    private fun speaks(port: Int, type: String): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, port), 300)
            socket.soTimeout = 1500
            if (type == CONNECT) {
                socket.getOutputStream().write(GREETING)
                val answer = ByteArray(4)
                DataInputStream(socket.getInputStream()).readFully(answer)
                String(answer, Charsets.US_ASCII) == "STLS"
            } else {
                val tls = SSLContext.getInstance("TLSv1.3").apply { init(null, arrayOf(AnyCertificate), null) }
                (tls.socketFactory.createSocket(socket, LOOPBACK, port, true) as SSLSocket).use {
                    it.startHandshake()
                    "CN=Adb" in (it.session.peerCertificates[0] as X509Certificate).subjectX500Principal.name
                }
            }
        }
    }.getOrDefault(false)

    private suspend fun turnOn(): Int? {
        if (!selfManaged) return null
        return try {
            Settings.Global.putInt(context.contentResolver, "adb_wifi_enabled", 1)
            delay(1500) // it needs a moment to start
            find(CONNECT, 8000) ?: find(CONNECT, 4000)
        } catch (e: SecurityException) {
            Log.w("DebuggingPorts", "Could not turn on Wireless debugging", e)
            null
        }
    }

    private suspend fun isOpen(port: Int) = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) } }.isSuccess
    }

    private suspend fun advertised(type: String, timeoutMs: Long): Int? {
        val nsd = context.getSystemService(NsdManager::class.java)
        val result = CompletableDeferred<Int>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        // Other devices at home announce the same service, so keep only this TV's own.
                        val mine = NetworkInterface.getNetworkInterfaces().asSequence().flatMap { it.inetAddresses.asSequence() }
                            .map { it.hostAddress?.substringBefore('%') }.toSet()
                        if (info.hostAddresses.any { it.hostAddress?.substringBefore('%') in mine }) result.complete(info.port)
                    }
                    override fun onResolveFailed(info: NsdServiceInfo, error: Int) = Unit
                })
            }
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) { result.cancel() }
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        return try {
            withTimeoutOrNull(timeoutMs) { runCatching { result.await() }.getOrNull() }?.takeIf { isOpen(it) }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    /** Only used to recognise a service on this very TV. Nothing is sent over it; the code itself secures pairing. */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object AnyCertificate : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val SETTLE_MS = 400L
        const val SEARCHERS = 4
        /** The range Android picks free ports from. */
        val PORTS = 32768..60999
        /** ADB's first message: CNXN, protocol version, largest message, then the length, sum and check of "host::". */
        val GREETING: ByteArray = "host::\u0000".toByteArray().let { name ->
            val cnxn = 0x4e584e43
            ByteBuffer.allocate(24 + name.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(cnxn).putInt(0x01000001).putInt(256 * 1024).putInt(name.size).putInt(name.sumOf { it.toInt() }).putInt(cnxn.inv())
                .put(name).array()
        }
        const val CONNECT = "_adb-tls-connect._tcp"
        const val PAIRING = "_adb-tls-pairing._tcp"
    }
}
