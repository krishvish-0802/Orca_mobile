package com.orcamobile.core.domain.printer

import com.orcamobile.core.model.PrinterReach
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.net.URI

/**
 * How the phone reaches printers from the networks it is on: at home, through a VPN from
 * anywhere, or not at all. Followed as networks come and go.
 */
interface NetworkReach {
    /** How [host] (an address or a name) is reached now, and again whenever networks change. */
    fun reach(host: String): Flow<PrinterReach>

    /** The phone's local network as a range, e.g. `192.168.1.0/24`; null off Wi-Fi and Ethernet. */
    val localNetwork: Flow<String?>

    /** Whether a VPN is on. */
    val vpnOn: Flow<Boolean>
}

/** Knows nothing of networks: every printer's reach is unknown. */
object NoNetworkReach : NetworkReach {
    override fun reach(host: String): Flow<PrinterReach> = flowOf(PrinterReach.UNKNOWN)
    override val localNetwork: Flow<String?> = flowOf(null)
    override val vpnOn: Flow<Boolean> = flowOf(false)
}

/** The host part of a printer's address (`http://192.168.1.5:80/`, `192.168.1.5`, `printer.local`). */
fun printerHostName(baseUrl: String): String? {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
    return runCatching { URI(withScheme).host }.getOrNull()?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotEmpty() }
}
