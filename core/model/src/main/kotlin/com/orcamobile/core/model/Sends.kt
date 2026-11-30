package com.orcamobile.core.model

/** A sliced file to send to a printer, as the desktop's print host upload queue takes it. */
data class SendRequest(
    val printer: SavedPrinter,
    val gcodePath: String,
    /** The name it gets on the printer. */
    val remoteName: String,
    val startPrint: Boolean,
    val options: PrintStartOptions = PrintStartOptions(),
)

/** Where a send stands. */
sealed interface SendStatus {
    data object Queued : SendStatus

    data class Sending(val percent: Int) : SendStatus

    /** Sent; [printing] when the printer was asked to start it. */
    data class Sent(val printing: Boolean) : SendStatus

    data class Failed(val message: String) : SendStatus

    data object Cancelled : SendStatus

    val finished: Boolean get() = this is Sent || this is Failed || this is Cancelled
}

data class QueuedSend(val id: Long, val request: SendRequest, val status: SendStatus = SendStatus.Queued)
