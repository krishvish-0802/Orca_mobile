package com.orcamobile.core.printer.usb

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.FanState
import com.orcamobile.core.model.Heater
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrintJob
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The printer on the phone's USB port: one serial line, shared by its live
 * connection and by prints. A print is streamed from the phone a line at a
 * time, each waiting for the firmware's "ok", with the line numbers and
 * checksums that let a garbled line be sent again; commands typed or tapped
 * meanwhile go between the print's lines.
 */
@Singleton
internal class UsbPrintSession @Inject constructor(
    private val link: UsbLink,
    dispatchers: CoroutineDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val _state = MutableStateFlow(PrinterState())
    val state: StateFlow<PrinterState> = _state.asStateFlow()
    private val _output = MutableSharedFlow<String>(extraBufferCapacity = 256)
    val output: SharedFlow<String> = _output.asSharedFlow()

    private val connecting = Mutex()

    @Volatile
    private var port: SerialPort? = null
    private var running: Job? = null

    private val answers = Channel<GcodeLines.Answer>(Channel.UNLIMITED)
    private val manual = ConcurrentLinkedQueue<String>()
    private val history = HashMap<Int, String>()
    private val resend = ArrayDeque<Int>()
    private var nextLine = 1

    private class Print(val file: File, val reader: BufferedReader, val started: Long, val deleteWhenDone: Boolean) {
        var bytesRead = 0L

        @Volatile var paused = false

        @Volatile var stopped = false
    }

    @Volatile
    private var print: Print? = null

    val connected: Boolean get() = port != null

    /** Opens the line at [baudRate] if it isn't open, and starts talking to the firmware. */
    suspend fun connect(baudRate: Int) = connecting.withLock {
        if (port != null) return@withLock
        _state.update { it.copy(link = PrinterLink.Connecting) }
        val opened = try {
            link.open(baudRate)
        } catch (e: IOException) {
            _state.update { it.copy(link = PrinterLink.Offline(e.message)) }
            throw e
        }
        port = opened
        history.clear()
        resend.clear()
        nextLine = 1
        running = scope.launch {
            val reader = launch { readLines(opened) }
            try {
                // Many boards restart when the line opens; give the firmware a moment.
                delay(BOOT_MILLIS)
                send(opened, "M110 N0", numbered = false)
                _state.update { it.copy(link = PrinterLink.Online, machine = MachineState.IDLE) }
                manual += "M155 S$TEMPERATURE_SECONDS"
                writeLoop(opened)
            } catch (e: Exception) {
                _state.update { it.copy(link = PrinterLink.Offline(e.message ?: e.javaClass.simpleName), machine = MachineState.UNKNOWN) }
            } finally {
                reader.cancel()
                disconnect()
            }
        }
    }

    private fun disconnect() {
        port?.let { runCatching { it.close() } }
        port = null
        print?.let { job ->
            runCatching { job.reader.close() }
            if (job.deleteWhenDone) job.file.delete()
        }
        if (print != null) _state.update { it.copy(machine = MachineState.ERROR, message = "The USB connection was lost during the print") }
        print = null
    }

    /** Queues G-code (one or more lines) to go between the print's lines. */
    fun send(gcode: String) {
        gcode.lines().mapNotNull(GcodeLines::clean).forEach(manual::add)
    }

    /** Starts printing [file], shown as [name]; the line must be open. [deleteWhenDone] for a copy made to print from. */
    fun print(file: File, name: String = file.name, deleteWhenDone: Boolean = false) {
        if (port == null) throw IOException("The USB printer isn't connected")
        if (print != null) throw IOException("The printer is already printing")
        print = Print(file, file.bufferedReader(), System.currentTimeMillis(), deleteWhenDone)
        _state.update { it.copy(machine = MachineState.PRINTING, job = PrintJob(name, 0.0, elapsedSeconds = 0), message = null) }
    }

    fun pause() {
        print?.paused = true
        _state.update { it.copy(machine = MachineState.PAUSED) }
    }

    fun resume() {
        print?.paused = false
        _state.update { it.copy(machine = MachineState.PRINTING) }
    }

    /** Stops feeding the print, then turns the heaters and part fan off. */
    fun stop() {
        print?.stopped = true
    }

    fun close() {
        running?.cancel()
    }

    private suspend fun writeLoop(port: SerialPort) {
        var lastTemperature = System.currentTimeMillis()
        while (scope.isActive) {
            if (resend.isNotEmpty()) {
                val number = resend.removeFirst()
                history[number]?.let { send(port, it, numbered = true, number = number) }
                continue
            }
            val typed = manual.poll()
            if (typed != null) {
                send(port, typed, numbered = true)
                continue
            }
            val job = print
            if (job != null && job.stopped) {
                finishPrint(job, MachineState.CANCELLED)
                STOP_GCODE.forEach(manual::add)
                continue
            }
            if (job != null && !job.paused) {
                val next = nextPrintLine(job)
                if (next == null) finishPrint(job, MachineState.FINISHED) else send(port, next, numbered = true)
                continue
            }
            // Firmwares without automatic reports are asked now and then.
            if (System.currentTimeMillis() - lastTemperature > TEMPERATURE_SECONDS * 2_000L) {
                lastTemperature = System.currentTimeMillis()
                send(port, "M105", numbered = true)
                continue
            }
            delay(IDLE_MILLIS)
        }
    }

    private fun nextPrintLine(job: Print): String? {
        while (true) {
            val raw = job.reader.readLine() ?: return null
            job.bytesRead += raw.length + 1
            val line = GcodeLines.clean(raw) ?: continue
            val total = job.file.length().coerceAtLeast(1)
            _state.update {
                it.copy(job = it.job?.copy(progress = (job.bytesRead.toDouble() / total).coerceAtMost(1.0), elapsedSeconds = (System.currentTimeMillis() - job.started) / 1_000))
            }
            return line
        }
    }

    private fun finishPrint(job: Print, outcome: MachineState) {
        runCatching { job.reader.close() }
        if (job.deleteWhenDone) job.file.delete()
        print = null
        _state.update { state -> state.copy(machine = outcome, job = state.job?.let { it.copy(progress = if (outcome == MachineState.FINISHED) 1.0 else it.progress) }) }
    }

    /** Sends [command] and waits for its "ok" (or a resend, handled by the loop). */
    private suspend fun send(port: SerialPort, command: String, numbered: Boolean, number: Int = nextLine) {
        val text = if (numbered) {
            history[number] = command
            history.remove(number - HISTORY_LINES)
            if (number == nextLine) nextLine++
            GcodeLines.numbered(number, command)
        } else {
            command
        }
        port.write((text + "\n").toByteArray(Charsets.US_ASCII))
        var silent = 0
        while (true) {
            val answer = withTimeoutOrNull(OK_TIMEOUT_MILLIS) { answers.receive() }
            when (answer) {
                null -> if (++silent >= OK_TIMEOUTS) return // An "ok" can be lost; carry on, as OctoPrint does.
                is GcodeLines.Answer.Ok -> return
                is GcodeLines.Answer.Busy -> silent = 0
                is GcodeLines.Answer.Resend -> {
                    // Everything from that line goes again, before anything new.
                    resend.clear()
                    (answer.from until nextLine).forEach(resend::addLast)
                    return
                }
                is GcodeLines.Answer.Error -> _state.update { it.copy(message = answer.message) }
                is GcodeLines.Answer.Info -> Unit
            }
        }
    }

    private suspend fun readLines(port: SerialPort) {
        val buffer = ByteArray(READ_BYTES)
        val line = StringBuilder()
        while (scope.isActive) {
            val count = port.read(buffer, READ_MILLIS)
            for (i in 0 until count) {
                val char = (buffer[i].toInt() and 0xFF).toChar()
                if (char == '\n' || char == '\r') {
                    if (line.isNotEmpty()) heard(line.toString())
                    line.setLength(0)
                } else {
                    line.append(char)
                }
            }
            if (count == 0) delay(1)
        }
    }

    private fun heard(line: String) {
        _output.tryEmit(line)
        val temperatures = GcodeLines.temperatures(line)
        if (temperatures.isNotEmpty()) {
            _state.update { state ->
                state.copy(
                    heaters = listOfNotNull(
                        temperatures['T']?.let { Heater(HeaterKind.NOZZLE, it.first, it.second) },
                        temperatures['B']?.let { Heater(HeaterKind.BED, it.first, it.second) },
                        temperatures['C']?.let { Heater(HeaterKind.CHAMBER, it.first, it.second) },
                    ),
                )
            }
        }
        val answer = GcodeLines.read(line)
        // Automatic temperature reports aren't answers.
        if (answer is GcodeLines.Answer.Info) return
        answers.trySend(answer)
    }

    /** What the session last set the fan to, as Marlin doesn't report it. */
    fun fanSet(percent: Int) = _state.update { it.copy(fans = listOf(FanState(FanKind.PART, percent))) }

    fun speedSet(percent: Int) = _state.update { it.copy(speedPercent = percent) }

    private companion object {
        const val BOOT_MILLIS = 2_500L
        const val IDLE_MILLIS = 50L
        const val READ_MILLIS = 200
        const val READ_BYTES = 4096
        const val OK_TIMEOUT_MILLIS = 15_000L
        const val OK_TIMEOUTS = 2
        const val HISTORY_LINES = 200
        const val TEMPERATURE_SECONDS = 2
        val STOP_GCODE = listOf("M104 S0", "M140 S0", "M107")
    }
}
