package com.orcamobile.core.domain.printer

import com.orcamobile.core.model.PrinterReach
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.model.SavedPrinter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject

/** The printer prints go to, what it's doing, and how many printers there are in all. */
data class ChosenPrinter(
    val printer: SavedPrinter,
    /** Null where its protocol reports nothing (upload only). */
    val state: PrinterState?,
    val count: Int,
    /** How the phone reaches it now: at home, remotely through a VPN, or not from here. */
    val reach: PrinterReach = PrinterReach.UNKNOWN,
)

/**
 * Follows the printer prints go to (the chosen one, else the first kept):
 * null while there is none.
 */
class WatchChosenPrinterUseCase @Inject constructor(
    private val printers: PrinterRepository,
    private val sessions: PrinterSessions,
    private val networkReach: NetworkReach = NoNetworkReach,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(): Flow<ChosenPrinter?> =
        combine(printers.printers, printers.selected) { list, selected ->
            (list.firstOrNull { it.id == selected } ?: list.firstOrNull())?.let { it to list.size }
        }.flatMapLatest { chosen ->
            val (printer, count) = chosen ?: return@flatMapLatest flowOf(null)
            val state = sessions.connection(printer)?.state ?: flowOf(null)
            val reach = printerHostName(printer.host.baseUrl)?.let(networkReach::reach) ?: flowOf(PrinterReach.UNKNOWN)
            combine(state, reach) { now, how -> ChosenPrinter(printer, now, count, how) }
        }
}
