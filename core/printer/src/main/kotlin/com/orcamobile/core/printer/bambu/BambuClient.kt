package com.orcamobile.core.printer.bambu

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.printer.http.CertificatePins
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import okhttp3.OkHttpClient

/**
 * Sending to a Bambu printer in Developer Mode: the sliced G-code goes over
 * FTPS as a .gcode.3mf ([GcodeProject]) and, to print, a `project_file`
 * command over MQTT. The test signs in to the broker and waits for a report,
 * which also checks the serial number.
 */
internal class BambuClient(config: PrintHostConfig, http: OkHttpClient, pins: CertificatePins) : PrintHostClient {
    private val sockets = BambuSockets(normalizeBaseUrl(config.baseUrl).host, http.socketFactory, pins)
    private val accessCode = config.apiKey?.trim().orEmpty()
    private val serial = config.device?.trim().orEmpty()

    private fun checkSettings() {
        if (accessCode.isEmpty()) throw IOException("Enter the access code shown on the printer's network settings")
        if (serial.isEmpty()) throw IOException("Enter the printer's serial number (in its device settings)")
    }

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        checkSettings()
        withNetworkRetries(sockets.host) {
            withContext(Dispatchers.IO) {
                BambuMqtt.open(sockets, serial, accessCode, keepAliveSeconds = TEST_SECONDS).use { mqtt ->
                    mqtt.publish(BambuCommands.requestTopic(serial), BambuCommands.pushAll().toByteArray())
                    try {
                        // The first report on the topic: the printer is there, and the serial is its own.
                        val print = generateSequence { mqtt.read() }
                            .filterIsInstance<MqttSession.Packet.Message>()
                            .firstNotNullOf { message ->
                                runCatching { Json.parseToJsonElement(message.payload.decodeToString()) as? JsonObject }.getOrNull()?.let(BambuCommands::printPart)
                            }
                        val state = BambuStatus.apply(print, PrinterState())
                        PrintHostInfo(listOfNotNull("Bambu Lab $serial", state.firmware).joinToString(", "))
                    } catch (e: SocketTimeoutException) {
                        throw IOException("The printer accepted the access code but sent nothing for serial $serial. Check the serial number.")
                    }
                }
            }
        }
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        checkSettings()
        val source = File(localPath)
        val name = remoteName.substringAfterLast('/').let { if (it.endsWith(".3mf", ignoreCase = true)) it else it.removeSuffix(".gcode") + ".gcode.3mf" }
        val (file, md5) = withContext(Dispatchers.IO) {
            if (source.extension.equals("3mf", ignoreCase = true)) {
                source to ""
            } else {
                val project = File.createTempFile("bambu", ".gcode.3mf", source.parentFile)
                project to GcodeProject.write(source, project)
            }
        }
        try {
            BambuFtps(sockets, accessCode).upload(file, name, onProgress)
        } finally {
            if (file != source) file.delete()
        }
        if (startPrint) {
            withContext(Dispatchers.IO) {
                BambuMqtt.open(sockets, serial, accessCode).use { mqtt ->
                    mqtt.publish(BambuCommands.requestTopic(serial), BambuCommands.projectFile(name, md5, options.timeLapse, options.heatedBedLeveling, options.filamentSlots).toByteArray())
                }
            }
        }
    }

    private companion object {
        /** How long the test waits for a report. */
        const val TEST_SECONDS = 5
    }
}
