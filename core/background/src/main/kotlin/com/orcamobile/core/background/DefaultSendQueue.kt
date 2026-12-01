package com.orcamobile.core.background

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.printer.PrintHostClientFactory
import com.orcamobile.core.domain.printer.PrintWatcher
import com.orcamobile.core.domain.printer.SendQueue
import com.orcamobile.core.model.QueuedSend
import com.orcamobile.core.model.SendRequest
import com.orcamobile.core.model.SendStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends one at a time, in the order queued, in a scope that outlives the
 * screens; [WorkKeeper] keeps the app running (with a notification) while
 * any are waiting or going. A print started this way is then watched.
 */
@Singleton
class DefaultSendQueue @Inject internal constructor(
    private val clients: PrintHostClientFactory,
    private val watcher: PrintWatcher,
    private val work: WorkKeeper,
    private val notifier: PrintAlerts,
    dispatchers: CoroutineDispatchers,
) : SendQueue {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val _sends = MutableStateFlow<List<QueuedSend>>(emptyList())
    override val sends: StateFlow<List<QueuedSend>> = _sends.asStateFlow()

    private val ids = AtomicLong()
    private val pending = Channel<Long>(Channel.UNLIMITED)

    @Volatile
    private var current: Pair<Long, Job>? = null

    init {
        scope.launch { for (id in pending) run(id) }
    }

    override fun enqueue(request: SendRequest): Long {
        val id = ids.incrementAndGet()
        _sends.update { it + QueuedSend(id, request) }
        pending.trySend(id)
        work.changed()
        return id
    }

    override fun cancel(id: Long) {
        update(id) { if (it.finished) it else SendStatus.Cancelled }
        current?.takeIf { it.first == id }?.second?.cancel()
        work.changed()
    }

    override fun clearFinished() = _sends.update { list -> list.filterNot { it.status.finished } }

    private suspend fun run(id: Long) {
        val send = _sends.value.firstOrNull { it.id == id }?.takeIf { it.status == SendStatus.Queued } ?: return
        val request = send.request
        update(id) { SendStatus.Sending(0) }
        val job = scope.launch {
            val result = clients.create(request.printer.host).upload(request.gcodePath, request.remoteName, request.startPrint, request.options) { sent, total ->
                val percent = if (total > 0) (sent * 100 / total).toInt() else 0
                update(id) { status -> if (status is SendStatus.Sending && status.percent != percent) SendStatus.Sending(percent) else status }
            }
            update(id) { status ->
                if (status == SendStatus.Cancelled) {
                    status
                } else {
                    result.fold({ SendStatus.Sent(request.startPrint) }, { e -> SendStatus.Failed(e.message ?: e.javaClass.simpleName) })
                }
            }
            if (result.isSuccess && request.startPrint) watcher.watch(request.printer)
            result.exceptionOrNull()?.takeUnless { it is CancellationException }?.let { e -> notifier.sendFailed(request.printer, request.remoteName, e.message ?: e.javaClass.simpleName) }
        }
        current = id to job
        try {
            job.join()
        } catch (e: CancellationException) {
            job.cancel()
            throw e
        } finally {
            current = null
            if (job.isCancelled) update(id) { if (it.finished) it else SendStatus.Cancelled }
            work.changed()
        }
    }

    private fun update(id: Long, transform: (SendStatus) -> SendStatus) =
        _sends.update { list -> list.map { if (it.id == id) it.copy(status = transform(it.status)) else it } }
}
