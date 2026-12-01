package com.orcamobile.core.printer.usb

import com.orcamobile.core.domain.printer.CameraSource
import com.orcamobile.core.domain.printer.FanControl
import com.orcamobile.core.domain.printer.GcodeConsole
import com.orcamobile.core.domain.printer.JobControl
import com.orcamobile.core.domain.printer.LightControl
import com.orcamobile.core.domain.printer.MotionControl
import com.orcamobile.core.domain.printer.PrintHistory
import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.domain.printer.PrinterFiles
import com.orcamobile.core.domain.printer.TemperatureControl
import com.orcamobile.core.model.Axis
import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.printer.PrintHostAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import okhttp3.OkHttpClient

/** The baud rate in the settings, or Marlin's usual 115200. */
internal fun PrintHostConfig.baudRate(): Int = device?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_BAUD

internal const val DEFAULT_BAUD = 115_200

/** A printer on the phone's USB port, live: it keeps trying to connect while watched. */
internal class UsbPrinterConnection(
    private val session: UsbPrintSession,
    private val baudRate: Int,
    context: CoroutineContext,
) : PrinterConnection {
    private val scope = CoroutineScope(SupervisorJob() + context)
    override val state: StateFlow<PrinterState> = session.state

    init {
        scope.launch {
            while (isActive) {
                if (!session.connected) runCatching { session.connect(baudRate) }
                delay(RETRY_MILLIS)
            }
        }
    }

    private fun command(gcode: String) = runCatching {
        if (state.value.link != PrinterLink.Online) throw IOException("The USB printer isn't connected")
        session.send(gcode)
    }

    override val jobs = object : JobControl {
        override suspend fun pause() = runCatching { session.pause() }

        override suspend fun resume() = runCatching { session.resume() }

        override suspend fun stop() = runCatching { session.stop() }
    }

    override val temperatures = object : TemperatureControl {
        override val heaters = setOf(HeaterKind.NOZZLE, HeaterKind.BED)

        override suspend fun setTarget(heater: HeaterKind, celsius: Int) = when (heater) {
            HeaterKind.NOZZLE -> command("M104 S${celsius.coerceAtLeast(0)}")
            HeaterKind.BED -> command("M140 S${celsius.coerceAtLeast(0)}")
            HeaterKind.CHAMBER -> command("M141 S${celsius.coerceAtLeast(0)}")
        }
    }

    override val fans = object : FanControl {
        override val fans = setOf(FanKind.PART)

        override suspend fun setFan(fan: FanKind, percent: Int) =
            command("M106 S${(percent.coerceIn(0, 100) * 255 / 100.0).roundToInt()}").onSuccess { session.fanSet(percent) }

        override val speedRange = 10..300

        override suspend fun setSpeed(percent: Int) = command("M220 S${percent.coerceIn(speedRange)}").onSuccess { session.speedSet(percent) }
    }

    override val motion = object : MotionControl {
        override suspend fun home(axes: Set<Axis>) = command(if (axes.isEmpty()) "G28" else "G28 " + axes.sorted().joinToString(" "))

        override val canJog = true

        override suspend fun jog(axis: Axis, millimetres: Double) = command("G91\nG1 $axis$millimetres F${if (axis == Axis.Z) 600 else 3000}\nG90")
    }

    override val light: LightControl? = null
    override val camera: CameraSource? = null
    override val files: PrinterFiles? = null
    override val history: PrintHistory? = null

    override val console = object : GcodeConsole {
        override suspend fun send(gcode: String) = command(gcode)

        override val output: Flow<String> = session.output
    }

    /** Stops trying to connect; the line stays open while a print runs. */
    override fun close() {
        scope.cancel()
    }

    private companion object {
        const val RETRY_MILLIS = 3_000L
    }
}

/** Printing over USB: the file is streamed from the phone, so sending it means printing it. */
internal class UsbClient(private val config: PrintHostConfig, private val session: UsbPrintSession) : PrintHostClient {

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        session.connect(config.baudRate())
        withTimeoutOrNull(BOOT_WAIT_MILLIS) { session.state.first { it.link == PrinterLink.Online } }
            ?: throw IOException("The printer didn't answer over USB. Check the baud rate (${config.baudRate()}).")
        val firmware = withTimeoutOrNull(ANSWER_MILLIS) {
            session.send("M115")
            session.output.first { it.contains("FIRMWARE_NAME", ignoreCase = true) }
        }
        PrintHostInfo(firmware?.substringAfter("FIRMWARE_NAME:")?.substringBefore(" SOURCE_CODE_URL")?.trim() ?: "USB printer at ${config.baudRate()} baud")
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        if (!startPrint) throw IOException("Over USB the phone sends the file as it prints: turn on \"Start printing after upload\".")
        session.connect(config.baudRate())
        withTimeoutOrNull(BOOT_WAIT_MILLIS) { session.state.first { it.link == PrinterLink.Online } }
            ?: throw IOException("The printer didn't answer over USB")
        // Printed from a copy of its own: slicing again meanwhile rewrites the original.
        val source = File(localPath)
        val copy = withContext(Dispatchers.IO) { File.createTempFile("usb-print", ".gcode", source.parentFile).also { source.copyTo(it, overwrite = true) } }
        try {
            session.print(copy, name = remoteName, deleteWhenDone = true)
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
        onProgress(source.length(), source.length())
    }

    private companion object {
        const val BOOT_WAIT_MILLIS = 10_000L
        const val ANSWER_MILLIS = 5_000L
    }
}

class UsbAdapter @Inject internal constructor(private val session: UsbPrintSession) : PrintHostAdapter {
    override val type = PrintHostType.USB_SERIAL

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = UsbClient(config, session)

    override fun connect(config: PrintHostConfig, http: OkHttpClient, context: CoroutineContext): PrinterConnection =
        UsbPrinterConnection(session, config.baudRate(), context)
}
