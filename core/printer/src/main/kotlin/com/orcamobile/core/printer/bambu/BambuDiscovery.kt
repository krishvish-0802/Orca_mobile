package com.orcamobile.core.printer.bambu

import com.orcamobile.core.model.DiscoveredPrinter
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.printer.discovery.Broadcasts
import com.orcamobile.core.printer.discovery.PrinterDiscoverer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject

/**
 * Bambu printers announce themselves with SSDP notices to UDP port 2021: their
 * serial number (USN), model code, name and address. Listening there finds
 * them, with the serial filled in; the access code is on the printer's screen.
 */
internal class BambuDiscovery @Inject constructor(private val broadcasts: Broadcasts) : PrinterDiscoverer {

    override fun discover(timeoutMillis: Long): Flow<DiscoveredPrinter> =
        broadcasts.listen(PORT, timeoutMillis, SEARCH.toByteArray(), listOf(SEARCH_PORT, PORT)).mapNotNull { parse(it.text, it.from) }

    internal companion object {
        const val PORT = 2021
        private const val SEARCH_PORT = 1990
        private const val SEARCH_TARGET = "urn:bambulab-com:device:3dprinter:1"
        private const val SEARCH =
            "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $SEARCH_TARGET\r\n\r\n"

        /** Model codes (DevModel) and the printers they are. */
        private val MODELS = mapOf(
            "3DPrinter-X1" to "X1", "3DPrinter-X1-Carbon" to "X1 Carbon", "C11" to "P1P", "C12" to "P1S", "C13" to "X1E",
            "N1" to "A1 mini", "N2S" to "A1", "O1D" to "H2D",
        )

        /** An SSDP notice from a Bambu printer → the printer; null for anything else. */
        fun parse(text: String, from: String): DiscoveredPrinter? {
            val headers = text.lines().mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon <= 0) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
            }.toMap()
            if (headers["nt"] != SEARCH_TARGET && headers["st"] != SEARCH_TARGET) return null
            val serial = headers["usn"]?.ifBlank { null } ?: return null
            val address = headers["location"]?.ifBlank { null } ?: from
            val modelCode = headers["devmodel.bambu.com"]
            val model = modelCode?.let { MODELS[it] ?: it }
            return DiscoveredPrinter(
                name = headers["devname.bambu.com"]?.ifBlank { null } ?: model?.let { "Bambu Lab $it" } ?: "Bambu Lab printer",
                model = model?.let { "Bambu Lab $it" },
                host = PrintHostConfig(PrintHostType.BAMBU_LAN, address, device = serial),
                uniqueId = serial,
            )
        }
    }
}
