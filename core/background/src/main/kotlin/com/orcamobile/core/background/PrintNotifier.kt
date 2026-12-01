package com.orcamobile.core.background

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.SavedPrinter
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** What the user hears about prints and sends. */
internal interface PrintAlerts {
    fun paused(printer: SavedPrinter)

    fun ended(printer: SavedPrinter, machine: MachineState, fileName: String?)

    fun sendFailed(printer: SavedPrinter, fileName: String, message: String)
}

/** The app's notifications about printers: the ongoing one while working, and when prints end. */
@Singleton
class PrintNotifier @Inject internal constructor(@ApplicationContext private val context: Context) : PrintAlerts {

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_WORK, context.getString(R.string.background_channel_work), NotificationManager.IMPORTANCE_LOW),
            )
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_PRINTS, context.getString(R.string.background_channel_prints), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    override fun paused(printer: SavedPrinter) = post(
        printer,
        context.getString(R.string.background_paused, printer.name),
        context.getString(R.string.background_paused_body),
    )

    override fun ended(printer: SavedPrinter, machine: MachineState, fileName: String?) {
        val title = when (machine) {
            MachineState.ERROR -> context.getString(R.string.background_failed, printer.name)
            MachineState.CANCELLED -> context.getString(R.string.background_cancelled, printer.name)
            else -> context.getString(R.string.background_finished, printer.name, fileName.orEmpty()).trim()
        }
        post(printer, title, null)
    }

    override fun sendFailed(printer: SavedPrinter, fileName: String, message: String) =
        post(printer, context.getString(R.string.background_send_failed, fileName, printer.name), message)

    /** The ongoing notification while sends or watches go on. */
    fun working(title: String, text: String?, percent: Int?) = NotificationCompat.Builder(context, CHANNEL_WORK)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(openApp())
        .apply { if (percent != null) setProgress(100, percent, false) }
        .build()

    /** Shows [notification] as [id], if the user allows notifications. */
    fun show(id: Int, notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun post(printer: SavedPrinter, title: String, text: String?) {
        val notification = NotificationCompat.Builder(context, CHANNEL_PRINTS)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        show(printer.id.hashCode(), notification)
    }

    private fun openApp(): PendingIntent? = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        const val CHANNEL_WORK = "printer_work"
        const val CHANNEL_PRINTS = "print_results"
        const val WORK_ID = 4201
    }
}
