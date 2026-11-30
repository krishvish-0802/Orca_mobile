package com.orcamobile.core.domain.printer

import com.orcamobile.core.model.FilamentSlotState
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions

/** Talks to one printer host (Moonraker, OctoPrint, ...). Failures come back as a failed [Result]. */
interface PrintHostClient {
    /** Checks that the host is reachable and is what its type says. */
    suspend fun testConnection(): Result<PrintHostInfo>

    /**
     * Uploads the G-code at [localPath] as [remoteName], optionally starting the print
     * with [options] (for hosts that take them). [onProgress] receives bytes sent and
     * the total, on a background thread.
     */
    suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions = PrintStartOptions(),
        onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> },
    ): Result<Unit>
}

/** Hosts that grant the app access when asked, once someone allows it on the printer (UltiMaker). */
interface PrintHostPairing {
    /** Asks for access and waits up to [timeoutMillis]; the result is the host settings with the granted credentials. */
    suspend fun pair(timeoutMillis: Long = 120_000): Result<PrintHostConfig>
}

/** Reads which filaments a host's printer has loaded, for hosts without a live connection (Creality's CFS, Flashforge's station). */
interface FilamentSlotReader {
    suspend fun slots(): Result<List<FilamentSlotState>>
}

/** Creates the [PrintHostClient] for a host's protocol. */
interface PrintHostClientFactory {
    fun create(config: PrintHostConfig): PrintHostClient

    /** How to ask the host for access; null where its protocol doesn't (most take a key typed in). */
    fun pairing(config: PrintHostConfig): PrintHostPairing? = null

    /** How to read the printer's loaded filaments without a live connection; null where it can't (or has a live connection). */
    fun slots(config: PrintHostConfig): FilamentSlotReader? = null
}
