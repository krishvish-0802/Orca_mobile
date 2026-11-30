package com.orcamobile.core.printer.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's USB host port: finding a printer's serial line and getting leave to use it. */
@Singleton
internal class UsbLink @Inject constructor(@ApplicationContext private val context: Context) {
    private val manager: UsbManager? = context.getSystemService(UsbManager::class.java)

    /** Devices refused already, by id, so the user isn't asked again until it's plugged in anew. */
    private val refused = mutableSetOf<Int>()

    /** The first USB device that looks like a printer's serial line. */
    fun printer(): UsbDevice? = manager?.deviceList?.values?.firstOrNull(SerialPorts::supports)

    /** Opens the plugged-in printer at [baudRate], asking the user for access first if needed. */
    suspend fun open(baudRate: Int): SerialPort {
        val usb = manager ?: throw IOException("This phone has no USB host support")
        val device = printer() ?: throw IOException("No printer on the USB port. Plug it in with an OTG cable.")
        if (!usb.hasPermission(device)) {
            if (device.deviceId in refused) throw IOException("Access to the USB printer was refused. Plug it in again to be asked again.")
            if (!askPermission(usb, device)) {
                refused += device.deviceId
                throw IOException("Access to the USB printer was refused.")
            }
        }
        val connection = usb.openDevice(device) ?: throw IOException("Couldn't open the USB printer")
        return try {
            SerialPorts.open(device, connection, baudRate)
        } catch (e: Exception) {
            connection.close()
            throw e
        }
    }

    private suspend fun askPermission(usb: UsbManager, device: UsbDevice): Boolean {
        val answer = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                answer.complete(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val intent = PendingIntent.getBroadcast(context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags)
            usb.requestPermission(device, intent)
            return withTimeoutOrNull(PERMISSION_MILLIS) { answer.await() } ?: false
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    private companion object {
        const val ACTION_PERMISSION = "com.orcamobile.USB_PERMISSION"
        const val PERMISSION_MILLIS = 60_000L
    }
}
