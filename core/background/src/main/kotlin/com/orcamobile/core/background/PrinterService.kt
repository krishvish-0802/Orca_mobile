package com.orcamobile.core.background

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.orcamobile.core.domain.printer.PrintWatcher
import com.orcamobile.core.domain.printer.SendQueue
import com.orcamobile.core.domain.printer.WatchedPrint
import com.orcamobile.core.model.QueuedSend
import com.orcamobile.core.model.SendStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * Keeps the app running while it sends to printers or watches prints, with an
 * ongoing notification saying what it's doing; gone once there's nothing to do.
 */
@AndroidEntryPoint
class PrinterService : Service() {
    @Inject lateinit var queue: SendQueue

    @Inject lateinit var watcher: PrintWatcher

    @Inject lateinit var notifier: PrintNotifier

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var following: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, PrintNotifier.WORK_ID, notifier.working(getString(R.string.background_working), null, null), type)
        if (following == null) {
            following = scope.launch {
                combine(queue.sends, watcher.watched) { sends, watched -> sends to watched }.collect { (sends, watched) ->
                    val active = sends.filterNot { it.status.finished }
                    if (active.isEmpty() && watched.isEmpty()) {
                        ServiceCompat.stopForeground(this@PrinterService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        notifier.show(PrintNotifier.WORK_ID, describe(active, watched))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun describe(active: List<QueuedSend>, watched: List<WatchedPrint>): android.app.Notification {
        val sending = active.firstOrNull { it.status is SendStatus.Sending }
        if (sending != null) {
            val percent = (sending.status as SendStatus.Sending).percent
            val waiting = active.size - 1
            return notifier.working(
                getString(R.string.background_sending, sending.request.remoteName, sending.request.printer.name),
                if (waiting > 0) getString(R.string.background_queued, waiting) else getString(R.string.background_sending_progress, percent),
                percent,
            )
        }
        if (watched.size == 1) {
            val print = watched.single()
            val percent = print.progress?.let { (it * 100).roundToInt() }
            return notifier.working(
                getString(R.string.background_watching, print.printer.name, print.fileName ?: print.machine.name.lowercase()),
                percent?.let { getString(R.string.background_sending_progress, it) },
                percent,
            )
        }
        return notifier.working(getString(R.string.background_watching_many, watched.size), null, null)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
