package com.controltv.remote.tv

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** Finds the ports of this TV's own debugging service, which change every time it starts. */
class DebuggingPorts(private val context: Context) {
    @Volatile private var known: Int? = null

    /** Once a phone has granted this, the TV can turn Wireless debugging back on by itself after a restart. */
    val selfManaged get() = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    suspend fun debugging(): Int? {
        known?.let { if (isOpen(it)) return it }
        val port = 5555.takeIf { isOpen(it) } ?: advertised(CONNECT, 2500) ?: turnOn()
        known = port
        return port
    }

    /** Open only while the TV shows a pairing code. */
    suspend fun pairing(): Int? = advertised(PAIRING, 5000)

    private suspend fun turnOn(): Int? {
        if (!selfManaged) return null
        return try {
            Settings.Global.putInt(context.contentResolver, "adb_wifi_enabled", 1)
            advertised(CONNECT, 8000)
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

    private companion object {
        const val CONNECT = "_adb-tls-connect._tcp"
        const val PAIRING = "_adb-tls-pairing._tcp"
    }
}
