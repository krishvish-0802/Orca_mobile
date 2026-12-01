package com.orcamobile.core.printer

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.printer.FilamentSlotReader
import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.domain.printer.PrintHostClientFactory
import com.orcamobile.core.domain.printer.PrintHostPairing
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.domain.printer.PrinterConnectionFactory
import com.orcamobile.core.model.PrintHostConfig
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Singleton
class DefaultPrintHostClientFactory @Inject constructor(
    adapters: Set<@JvmSuppressWildcards PrintHostAdapter>,
    private val http: OkHttpClient,
    private val dispatchers: CoroutineDispatchers,
) : PrintHostClientFactory {
    private val byType = adapters.associateBy { it.type }

    override fun create(config: PrintHostConfig): PrintHostClient {
        val adapter = byType[config.type] ?: error("No adapter registered for ${config.type}")
        return BackgroundPrintHostClient(adapter.create(config, http), dispatchers.io)
    }

    override fun pairing(config: PrintHostConfig): PrintHostPairing? {
        val pairing = byType[config.type]?.create(config, http) as? PrintHostPairing ?: return null
        return object : PrintHostPairing {
            override suspend fun pair(timeoutMillis: Long) = withContext(dispatchers.io) { pairing.pair(timeoutMillis) }
        }
    }

    override fun slots(config: PrintHostConfig): FilamentSlotReader? {
        val reader = byType[config.type]?.create(config, http) as? FilamentSlotReader ?: return null
        return object : FilamentSlotReader {
            override suspend fun slots() = withContext(dispatchers.io) { reader.slots() }
        }
    }
}

/** Live connections, from the adapter of each printer's protocol. */
@Singleton
class DefaultPrinterConnectionFactory @Inject constructor(
    adapters: Set<@JvmSuppressWildcards PrintHostAdapter>,
    private val http: OkHttpClient,
    private val dispatchers: CoroutineDispatchers,
) : PrinterConnectionFactory {
    private val byType = adapters.associateBy { it.type }

    override fun connect(host: PrintHostConfig): PrinterConnection? = byType[host.type]?.connect(host, http, dispatchers.io)
}
