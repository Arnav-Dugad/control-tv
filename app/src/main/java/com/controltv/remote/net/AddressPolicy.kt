package com.controltv.remote.net

import java.net.InetAddress

/**
 * Decides where the app may connect. The TV's debug port gives full control of the TV, so it must
 * only ever be reached over a home network or an encrypted private tunnel, never the open internet.
 */
object AddressPolicy {
    enum class Route { LOCAL, TAILSCALE, PUBLIC }

    fun classify(address: InetAddress): Route {
        val b = address.address.map { it.toInt() and 0xFF }
        if (b.size == 4) {
            return when {
                b[0] == 100 && b[1] in 64..127 -> Route.TAILSCALE
                b[0] == 10 || b[0] == 127 -> Route.LOCAL
                b[0] == 172 && b[1] in 16..31 -> Route.LOCAL
                b[0] == 192 && b[1] == 168 -> Route.LOCAL
                b[0] == 169 && b[1] == 254 -> Route.LOCAL
                else -> Route.PUBLIC
            }
        }
        val tailscalePrefix = listOf(0xFD, 0x7A, 0x11, 0x5C, 0xA1, 0xE0)
        return when {
            b.take(6) == tailscalePrefix -> Route.TAILSCALE
            b[0] and 0xFE == 0xFC -> Route.LOCAL
            b[0] == 0xFE && b[1] and 0xC0 == 0x80 -> Route.LOCAL
            address.isLoopbackAddress -> Route.LOCAL
            else -> Route.PUBLIC
        }
    }

    /** Picks an allowed address, or null if the name only points at public ones. */
    fun pick(addresses: List<InetAddress>): Pair<InetAddress, Route>? =
        addresses.map { it to classify(it) }.firstOrNull { it.second != Route.PUBLIC }
}
