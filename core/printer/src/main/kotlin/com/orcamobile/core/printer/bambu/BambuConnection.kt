package com.orcamobile.core.printer.bambu

import com.orcamobile.core.domain.printer.CameraSource
import com.orcamobile.core.domain.printer.FanControl
import com.orcamobile.core.domain.printer.GcodeConsole
import com.orcamobile.core.domain.printer.JobControl
import com.orcamobile.core.domain.printer.LightControl
import com.orcamobile.core.domain.printer.MotionControl
import com.orcamobile.core.domain.printer.PrintHistory
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.domain.printer.PrinterFiles
import com.orcamobile.core.domain.printer.TemperatureControl
import com.orcamobile.core.model.Axis
import com.orcamobile.core.model.CameraFeed
import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.model.PrinterFile
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/**
 * A Bambu printer in Developer Mode, live: its MQTT broker (TLS, port 8883,
 * "bblp" and the access code) pushes `device/<serial>/report`, and takes
 * commands on `device/<serial>/request`; files over FTPS; the camera of the P1
 * and A1 series over its JPEG socket on port 6000. Built from the community's
 * notes on the LAN protocol; not yet tried on a printer.
 */
internal class BambuConnection(
    private val sockets: BambuSockets,
    private val serial: String,
    private val accessCode: String,
    context: CoroutineContext,
    private val keepAliveSeconds: Int = 60,
) : PrinterConnection {
    private val scope = CoroutineScope(SupervisorJob() + context)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(PrinterState())
    override val state: StateFlow<PrinterState> = _state.asStateFlow()

    @Volatile
    private var session: MqttSession? = null

    /** Everything the printer has reported, merged. */
    @Volatile
    private var report = JsonObject(emptyMap())

    init {
        scope.launch { keepConnected() }
    }

    private suspend fun keepConnected() {
        var backoff = MIN_BACKOFF_MILLIS
        while (scope.isActive) {
            try {
                val mqtt = withContext(Dispatchers.IO) { BambuMqtt.open(sockets, serial, accessCode, keepAliveSeconds) }
                session = mqtt
                backoff = MIN_BACKOFF_MILLIS
                val pinger = scope.launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(keepAliveSeconds * 1_000L / 2)
                        runCatching { mqtt.ping() }
                    }
                }
                try {
                    withContext(Dispatchers.IO) {
                        mqtt.publish(BambuCommands.requestTopic(serial), BambuCommands.pushAll().toByteArray())
                        while (isActive) {
                            val packet = mqtt.read()
                            if (packet is MqttSession.Packet.Message) handle(packet.payload)
                        }
                    }
                } finally {
                    pinger.cancel()
                    session = null
                    runCatching { mqtt.close() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(link = PrinterLink.Offline(e.message ?: e.javaClass.simpleName)) }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MILLIS)
            }
        }
    }

    private fun handle(payload: ByteArray) {
        val message = runCatching { json.parseToJsonElement(payload.decodeToString()) as? JsonObject }.getOrNull() ?: return
        val print = BambuCommands.printPart(message) ?: return
        report = BambuStatus.merge(report, print)
        val merged = report
        _state.update { BambuStatus.apply(merged, it).copy(link = PrinterLink.Online) }
    }

    /** Publishes [command] on the request topic. */
    private suspend fun send(command: String): Result<Unit> = runCatching {
        val mqtt = session ?: throw IOException("Not connected to the printer")
        withContext(Dispatchers.IO) { mqtt.publish(BambuCommands.requestTopic(serial), command.toByteArray()) }
    }.onFailure { if (it is CancellationException) throw it }

    override val jobs = object : JobControl {
        override suspend fun pause() = send(BambuCommands.job("pause"))

        override suspend fun resume() = send(BambuCommands.job("resume"))

        override suspend fun stop() = send(BambuCommands.job("stop"))
    }

    override val temperatures = object : TemperatureControl {
        override val heaters = setOf(HeaterKind.NOZZLE, HeaterKind.BED)

        override suspend fun setTarget(heater: HeaterKind, celsius: Int) = when (heater) {
            HeaterKind.NOZZLE -> send(BambuCommands.gcode("M104 S${celsius.coerceAtLeast(0)}"))
            HeaterKind.BED -> send(BambuCommands.gcode("M140 S${celsius.coerceAtLeast(0)}"))
            HeaterKind.CHAMBER -> Result.failure(IllegalArgumentException("The chamber temperature can't be set here"))
        }
    }

    override val fans = object : FanControl {
        override val fans = setOf(FanKind.PART, FanKind.AUXILIARY, FanKind.CHAMBER)

        override suspend fun setFan(fan: FanKind, percent: Int): Result<Unit> {
            // Bambu numbers its fans: 1 part cooling, 2 auxiliary, 3 chamber.
            val index = when (fan) {
                FanKind.PART -> 1
                FanKind.AUXILIARY -> 2
                FanKind.CHAMBER -> 3
            }
            return send(BambuCommands.gcode("M106 P$index S${(percent.coerceIn(0, 100) * 255 / 100.0).roundToInt()}"))
        }

        override val speedRange = BambuStatus.SPEED_LEVELS.values.min()..BambuStatus.SPEED_LEVELS.values.max()

        /** The printer runs at four speeds: the nearest is chosen. */
        override suspend fun setSpeed(percent: Int): Result<Unit> {
            val level = BambuStatus.SPEED_LEVELS.minBy { (_, speed) -> kotlin.math.abs(speed - percent) }.key
            return send(BambuCommands.speed(level))
        }
    }

    override val motion = object : MotionControl {
        override suspend fun home(axes: Set<Axis>) = send(BambuCommands.gcode(if (axes.isEmpty()) "G28" else "G28 " + axes.sorted().joinToString(" ")))

        override val canJog = true

        override suspend fun jog(axis: Axis, millimetres: Double) =
            send(BambuCommands.gcode("M211 S\nM211 X1 Y1 Z1\nM1002 push_ref_mode\nG91\nG1 $axis$millimetres F${if (axis == Axis.Z) 600 else 3000}\nM1002 pop_ref_mode\nM211 R"))
    }

    override val light = object : LightControl {
        override suspend fun setLight(on: Boolean) = send(BambuCommands.light(on))
    }

    override val camera = object : CameraSource {
        override suspend fun open(): Result<CameraFeed> = runCatching {
            // The X1 series streams over RTSP (its report names the address); the others over a JPEG socket.
            val rtsp = ((report["ipcam"] as? JsonObject)?.get("rtsp_url") as? JsonPrimitive)?.contentOrNull
            if (rtsp != null && rtsp.startsWith("rtsp")) throw IOException("This printer's camera streams over RTSP, which the app doesn't show yet")
            CameraFeed.Socket(BambuCamera.PROTOCOL, sockets.host, BambuCamera.PORT, BambuMqtt.USER, accessCode)
        }

        override suspend fun release() = Unit
    }

    override val files = object : PrinterFiles {
        private val ftps = BambuFtps(sockets, accessCode)

        override suspend fun list(folder: String?) = runCatching { ftps.list().filter { folder == null || it.path.startsWith("$folder/") } }

        override suspend fun print(file: PrinterFile, options: PrintStartOptions): Result<Unit> = if (file.name.endsWith(".3mf", ignoreCase = true)) {
            send(BambuCommands.projectFile(file.path.trimStart('/'), md5 = "", timeLapse = options.timeLapse, bedLeveling = options.heatedBedLeveling, slots = options.filamentSlots))
        } else {
            send(BambuCommands.gcodeFile(file.path))
        }

        override suspend fun delete(files: List<PrinterFile>) = runCatching { files.forEach { ftps.delete(it.path) } }
    }

    // The printer's history lives in Bambu's cloud.
    override val history: PrintHistory? = null

    override val console = object : GcodeConsole {
        override suspend fun send(gcode: String) = this@BambuConnection.send(BambuCommands.gcode(gcode))

        override val output: Flow<String>? = null
    }

    override fun close() {
        scope.cancel()
        runCatching { session?.close() }
    }

    private companion object {
        const val MIN_BACKOFF_MILLIS = 2_000L
        const val MAX_BACKOFF_MILLIS = 30_000L
    }
}

/** Opening the printer's MQTT session. */
internal object BambuMqtt {
    const val PORT = 8883
    const val USER = "bblp"

    /** Signs in and subscribes to the printer's reports. Blocking. */
    fun open(sockets: BambuSockets, serial: String, accessCode: String, keepAliveSeconds: Int = 60): MqttSession {
        val socket = sockets.open(PORT)
        // Reports can take a while between pushes; pings keep the line up.
        socket.soTimeout = keepAliveSeconds * 2_000
        val session = MqttSession(socket)
        try {
            session.connect("orca-mobile-" + UUID.randomUUID().toString().take(8), USER, accessCode, keepAliveSeconds)
            session.subscribe(BambuCommands.reportTopic(serial))
            return session
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }
}
