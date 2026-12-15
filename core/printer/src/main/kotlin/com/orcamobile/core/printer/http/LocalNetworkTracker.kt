package com.orcamobile.core.printer.http

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.RouteInfo
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress

/**
 * The phone's local networks (Wi-Fi, Ethernet) with the address ranges they are on, and what
 * an active VPN (Tailscale or similar) routes, followed from the moment they are first asked
 * for. [snapshot] is the latest; [changes] ticks whenever it changes.
 */
internal class LocalNetworkTracker(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    // In the order they became available: the newest local network is the current one.
    private val local = LinkedHashMap<Network, List<IpPrefix>>()
    private val vpns = HashMap<Network, List<IpPrefix>>()
    private var registered = false
    private val _changes = MutableStateFlow(0)

    /** Ticks on every change to the networks; starts following them. */
    val changes: StateFlow<Int>
        get() {
            start()
            return _changes.asStateFlow()
        }

    /** The current local network; null while there is none. */
    @Synchronized
    fun current(): Network? {
        start()
        return local.keys.lastOrNull()
    }

    @Synchronized
    fun snapshot(): NetworkSnapshot<Network> {
        start()
        return NetworkSnapshot(
            local = local.entries.reversed().map { (network, ranges) -> LocalNet(network, ranges) },
            vpnRoutes = if (vpns.isEmpty()) null else vpns.values.flatten(),
        )
    }

    /**
     * The local network to send traffic for [address] over: the one whose range it is in.
     * Anything else (a home address seen from another Wi-Fi, carried by a VPN) keeps the
     * default route. With no ranges known yet, the current local network, as before.
     */
    @Synchronized
    fun networkFor(address: InetAddress): Network? {
        start()
        if (local.values.all { it.isEmpty() }) return local.keys.lastOrNull()
        return snapshot().localFor(address)
    }

    @Synchronized
    private fun start() {
        if (registered) return
        registered = true
        val manager = connectivity ?: return
        val localRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        runCatching { manager.registerNetworkCallback(localRequest, Callback(manager, local)) }
        val vpnRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching { manager.registerNetworkCallback(vpnRequest, Callback(manager, vpns, routes = true)) }
        // The callbacks report networks a moment later; until then ask directly.
        runCatching {
            @Suppress("DEPRECATION")
            for (network in manager.allNetworks) {
                val capabilities = manager.getNetworkCapabilities(network) ?: continue
                val properties = manager.getLinkProperties(network)
                when {
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> vpns[network] = properties.routeRanges()
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> local[network] = properties.addressRanges()
                }
            }
        }
        _changes.value++
    }

    /** Keeps [into] up to date with the networks a request matches. */
    private inner class Callback(
        private val manager: ConnectivityManager,
        private val into: MutableMap<Network, List<IpPrefix>>,
        private val routes: Boolean = false,
    ) : ConnectivityManager.NetworkCallback() {
        private fun ranges(properties: LinkProperties?) = if (routes) properties.routeRanges() else properties.addressRanges()

        override fun onAvailable(network: Network) = update {
            into.remove(network)
            into[network] = ranges(runCatching { manager.getLinkProperties(network) }.getOrNull())
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = update {
            if (network in into) into[network] = ranges(linkProperties)
        }

        override fun onLost(network: Network) = update { into.remove(network) }

        private fun update(change: () -> Unit) {
            synchronized(this@LocalNetworkTracker) { change() }
            _changes.value++
        }
    }
}

/** The ranges a network's own addresses are on (192.168.1.23/24 → 192.168.1.0/24). */
private fun LinkProperties?.addressRanges(): List<IpPrefix> =
    this?.linkAddresses.orEmpty().map { IpPrefix(it.address, it.prefixLength) }

/** The ranges a VPN carries, as its routes say (not the ones it excludes). */
private fun LinkProperties?.routeRanges(): List<IpPrefix> = this?.routes.orEmpty().mapNotNull { route ->
    // Before Android 13 a route can't say it excludes a range; all are taken as carried.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && route.type != RouteInfo.RTN_UNICAST) return@mapNotNull null
    IpPrefix(route.destination.address, route.destination.prefixLength)
}
