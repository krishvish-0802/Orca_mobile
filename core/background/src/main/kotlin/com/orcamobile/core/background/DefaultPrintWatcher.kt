package com.orcamobile.core.background

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.printer.PrintWatcher
import com.orcamobile.core.domain.printer.PrinterSessions
import com.orcamobile.core.domain.printer.WatchedPrint
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.SavedPrinter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Follows each watched printer's live state and says when its print ends:
 * finished, stopped, failed, or paused by the printer (a runout). A printer
 * that never starts printing is let go after [startGraceMillis].
 */
@Singleton
class DefaultPrintWatcher @Inject internal constructor(
    private val sessions: PrinterSessions,
    private val notifier: PrintAlerts,
    private val work: WorkKeeper,
    dispatchers: CoroutineDispatchers,
) : PrintWatcher {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val _watched = MutableStateFlow<List<WatchedPrint>>(emptyList())
    override val watched: StateFlow<List<WatchedPrint>> = _watched.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()

    internal var startGraceMillis = 3 * 60_000L

    @Synchronized
    override fun watch(printer: SavedPrinter) {
        if (jobs[printer.id]?.isActive == true) return
        val connection = sessions.connection(printer) ?: return
        _watched.update { list -> list.filterNot { it.printer.id == printer.id } + WatchedPrint(printer, MachineState.UNKNOWN, null, null) }
        work.changed()
        jobs[printer.id] = scope.launch {
            val started = System.currentTimeMillis()
            var printed = false
            var last = MachineState.UNKNOWN
            connection.state.collect { state ->
                if (state.link != PrinterLink.Online) return@collect
                val machine = state.machine
                _watched.update { list ->
                    list.map { if (it.printer.id == printer.id) it.copy(machine = machine, progress = state.job?.progress, fileName = state.job?.fileName) else it }
                }
                if (machine in PRINTING) printed = true
                when {
                    printed && machine == MachineState.PAUSED && last != MachineState.PAUSED && last != MachineState.PAUSING -> notifier.paused(printer)
                    printed && machine in ENDED -> {
                        notifier.ended(printer, machine, state.job?.fileName)
                        stop(printer.id)
                    }
                    !printed && machine !in STARTING && System.currentTimeMillis() - started > startGraceMillis -> stop(printer.id)
                }
                last = machine
            }
        }
    }

    @Synchronized
    override fun stop(printerId: String) {
        jobs.remove(printerId)?.cancel()
        _watched.update { list -> list.filterNot { it.printer.id == printerId } }
        work.changed()
    }

    private companion object {
        val PRINTING = setOf(MachineState.PRINTING, MachineState.PAUSING, MachineState.PAUSED, MachineState.STOPPING)
        val STARTING = setOf(MachineState.PREPARING, MachineState.BUSY, MachineState.UNKNOWN)
        val ENDED = setOf(MachineState.FINISHED, MachineState.CANCELLED, MachineState.ERROR, MachineState.IDLE)
    }
}
