package com.orcamobile.core.printer.bambu

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.printer.PrintHostAdapter
import com.orcamobile.core.printer.http.CertificatePins
import com.orcamobile.core.printer.http.normalizeBaseUrl
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import okhttp3.OkHttpClient

/** Bambu Lab printers in LAN-only Developer Mode. */
class BambuAdapter @Inject internal constructor(private val pins: CertificatePins) : PrintHostAdapter {
    override val type = PrintHostType.BAMBU_LAN

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = BambuClient(config, http, pins)

    /** Live once the access code and serial number are known. */
    override fun connect(config: PrintHostConfig, http: OkHttpClient, context: CoroutineContext): PrinterConnection? {
        val code = config.apiKey?.trim()?.ifEmpty { null } ?: return null
        val serial = config.device?.trim()?.ifEmpty { null } ?: return null
        return BambuConnection(BambuSockets(normalizeBaseUrl(config.baseUrl).host, http.socketFactory, pins), serial, code, context)
    }
}
