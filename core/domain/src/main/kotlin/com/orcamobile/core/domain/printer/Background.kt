package com.orcamobile.core.domain.printer

import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.QueuedSend
import com.orcamobile.core.model.SavedPrinter
import com.orcamobile.core.model.SendRequest
import kotlinx.coroutines.flow.StateFlow

/**
 * Sends, one after another, carried on while the app is in the background
 * (with a notification), as the desktop's print host upload queue.
 */
interface SendQueue {
    /** Every send since the app started, oldest first, until cleared. */
    val sends: StateFlow<List<QueuedSend>>

    /** Queues [request]; returns its id. */
    fun enqueue(request: SendRequest): Long

    fun cancel(id: Long)

    /** Forgets the sends that finished. */
    fun clearFinished()
}

/** A print being watched, to say when it ends. */
data class WatchedPrint(val printer: SavedPrinter, val machine: MachineState, val progress: Double?, val fileName: String?)

/**
 * Watches prints and notifies when one finishes, fails or pauses (a filament
 * runout, a jam), keeping the app connected to the printer meanwhile.
 */
interface PrintWatcher {
    val watched: StateFlow<List<WatchedPrint>>

    /** Starts watching [printer] until its print ends; nothing where the printer has no live connection. */
    fun watch(printer: SavedPrinter)

    fun stop(printerId: String)
}
