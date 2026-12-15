package com.orcamobile.core.printer.http

import com.orcamobile.core.model.PrinterReach
import java.net.Inet4Address
import java.net.InetAddress

/** An address range: [address] with its first [prefixLength] bits fixed, e.g. 192.168.1.0/24. */
internal data class IpPrefix(val address: InetAddress, val prefixLength: Int) {

    fun contains(other: InetAddress): Boolean {
        val mine = address.address
        val theirs = other.address
        if (mine.size != theirs.size || prefixLength < 0 || prefixLength > mine.size * 8) return false
        var bits = prefixLength
        for (i in mine.indices) {
            if (bits <= 0) return true
            val mask = if (bits >= 8) 0xFF else (0xFF shl (8 - bits)) and 0xFF
            if ((mine[i].toInt() and mask) != (theirs[i].toInt() and mask)) return false
            bits -= 8
        }
        return true
    }

    /** The range's first address and length, e.g. `192.168.1.0/24`. */
    override fun toString(): String {
        val bytes = address.address.copyOf()
        var bits = prefixLength
        for (i in bytes.indices) {
            val mask = when {
                bits >= 8 -> 0xFF
                bits <= 0 -> 0
                else -> (0xFF shl (8 - bits)) and 0xFF
            }
            bytes[i] = (bytes[i].toInt() and mask).toByte()
            bits -= 8
        }
        return "${InetAddress.getByAddress(bytes).hostAddress}/$prefixLength"
    }
}

/** A local network (Wi-Fi, Ethernet) and the address ranges it is on. */
internal data class LocalNet<N>(val network: N, val ranges: List<IpPrefix>)

/** The phone's networks at a moment: its local ones, and what an active VPN routes. */
internal data class NetworkSnapshot<N>(
    val local: List<LocalNet<N>> = emptyList(),
    /** Null while no VPN is on. */
    val vpnRoutes: List<IpPrefix>? = null,
) {
    /** The local network [address] is on, which reaches it directly; null for none. */
    fun localFor(address: InetAddress): N? = local.firstOrNull { net -> net.ranges.any { it.contains(address) } }?.network

    fun reachOf(address: InetAddress): PrinterReach = when {
        localFor(address) != null -> PrinterReach.HOME
        vpnRoutes?.any { it.contains(address) } == true -> PrinterReach.REMOTE
        address.isOnLan() -> PrinterReach.AWAY
        else -> PrinterReach.UNKNOWN
    }

    /** The first local network's IPv4 range, as a person would type it into Tailscale. */
    val localRange: String? get() = local.firstNotNullOfOrNull { net -> net.ranges.firstOrNull { it.address is Inet4Address } }?.toString()
}
