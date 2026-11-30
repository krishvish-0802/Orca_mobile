package com.orcamobile.core.printer.flashforge

import com.orcamobile.core.domain.printer.FilamentSlotReader
import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.FilamentSlotState
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.TcpConsole
import com.orcamobile.core.printer.http.TcpConsole.Message.Command
import com.orcamobile.core.printer.http.TcpConsole.Message.Data
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Flashforge printers, as desktop OrcaSlicer's Flashforge class
 * (src/slic3r/Utils/Flashforge.cpp): with the serial number ([PrintHostConfig.device])
 * and check code ([PrintHostConfig.apiKey]), the local HTTP API on port 8898
 * (`detail` to test, `uploadGcode` to send); without them, the older protocol
 * over TCP port 8899 (`~M28` with the file's bytes, `~M29` to save, `~M23` to print).
 */
internal class FlashforgeClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient, FilamentSlotReader {
    private val host = normalizeBaseUrl(config.baseUrl).host
    private val serial = config.device?.trim()?.ifEmpty { null }
    private val checkCode = config.apiKey?.trim()?.ifEmpty { null }
    private val localApi = serial != null && checkCode != null
    private val console = TcpConsole(host, CONSOLE_PORT, http.socketFactory)

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        withNetworkRetries(host) {
            if (localApi) {
                val detail = request("detail", buildJsonObject { put("serialNumber", serial); put("checkCode", checkCode) }.toString())
                val name = ((detail["detail"] as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull
                PrintHostInfo(listOfNotNull("Flashforge local API", name).joinToString(": "))
            } else {
                console.run(listOf(CONTROL))
                PrintHostInfo("Flashforge (serial over TCP)")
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
        val file = File(localPath)
        val name = safeName(remoteName, file.extension.ifEmpty { "gcode" })
        if (localApi) uploadLocal(file, name, startPrint, options.filamentSlots, onProgress) else uploadTcp(file, name, startPrint, onProgress)
    }

    /** The material station's slots (`detail`), through the local API only. */
    override suspend fun slots(): Result<List<FilamentSlotState>> = runCatching {
        if (!localApi) return@runCatching emptyList()
        stationSlots(request("detail", detailBody()))
    }

    private fun detailBody() = buildJsonObject { put("serialNumber", serial); put("checkCode", checkCode) }.toString()

    private suspend fun uploadLocal(file: File, name: String, startPrint: Boolean, mapping: Map<Int, Int>, onProgress: (Long, Long) -> Unit) {
        val slots = if (mapping.isNotEmpty()) stationSlots(request("detail", detailBody())) else emptyList()
        val mappings = materialMappings(mapping, slots)
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("gcodeFile", name, ProgressRequestBody(file, onProgress))
            .build()
        val request = Request.Builder().url(url("uploadGcode"))
            .header("serialNumber", serial!!)
            .header("checkCode", checkCode!!)
            .header("fileSize", file.length().toString())
            .header("printNow", startPrint.toString())
            .header("levelingBeforePrint", "false")
            .header("flowCalibration", "false")
            .header("firstLayerInspection", "false")
            .header("timeLapseVideo", "false")
            .header("useMatlStation", (mappings.isNotEmpty()).toString())
            .header("gcodeToolCnt", mappings.size.toString())
            .header("materialMappings", Base64.getEncoder().encodeToString(JsonArray(mappings).toString().toByteArray()))
            .post(form)
            .build()
        validate(http.newCall(request).await().bodyOrThrow())
    }

    private suspend fun uploadTcp(file: File, name: String, startPrint: Boolean, onProgress: (Long, Long) -> Unit) {
        console.run(listOf(CONTROL, Command("~M115\r\n"), Command("~M650\r\n"), Command("~M119\r\n")))
        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
        val chunks = (bytes.indices step CHUNK).map { Data(bytes, it, minOf(CHUNK, bytes.size - it)) }
        val total = bytes.size.toLong()
        console.run(listOf(Command("~M28 ${bytes.size} 0:/user/$name")) + chunks) { index ->
            if (index > 0) onProgress(minOf(index.toLong() * CHUNK, total), total)
        }
        // The printer needs a while before it saves what it took.
        console.run(listOf(Command("~M29\r\n")), gapMillis = SAVE_DELAY_MILLIS)
        if (startPrint) console.run(listOf(Command("~M23 0:/user/$name")))
    }

    private suspend fun request(path: String, body: String): JsonObject {
        val text = http.newCall(Request.Builder().url(url(path)).post(body.toRequestBody(JSON)).build()).await().bodyOrThrow()
        return validate(text)
    }

    private fun url(path: String) = "http://$host:$API_PORT/$path"

    internal companion object {
        private const val API_PORT = 8898
        private const val CONSOLE_PORT = 8899
        private const val CHUNK = 4096
        private const val SAVE_DELAY_MILLIS = 3_000L
        private val CONTROL = Command("~M601 S1\r\n")
        private val JSON = "application/json".toMediaType()

        /** The answer as JSON, or why the printer refused (`code`/`err` other than 0, with `message`/`msg`). */
        fun validate(body: String): JsonObject {
            val answer = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: throw IOException("Flashforge returned an invalid JSON response.")
            val code = ((answer["code"] ?: answer["err"]) as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
            if (code != null && code != 0) {
                val message = ((answer["message"] ?: answer["msg"]) as? JsonPrimitive)?.contentOrNull ?: "Request failed"
                throw IOException("Flashforge local API error $code: $message")
            }
            return answer
        }

        /** `detail.matlStationInfo.slotInfos` (either case, numbers as text or numbers) → slots by their slot id. */
        fun stationSlots(detail: JsonObject): List<FilamentSlotState> {
            val inner = detail["detail"] as? JsonObject ?: detail
            val station = (inner["matlStationInfo"] ?: inner["MatlStationInfo"]) as? JsonObject ?: return emptyList()
            val infos = (station["slotInfos"] ?: station["SlotInfos"]) as? JsonArray ?: return emptyList()
            return infos.filterIsInstance<JsonObject>().mapIndexed { i, slot ->
                fun text(name: String) = (slot[name] as? JsonPrimitive)?.contentOrNull
                val id = text("slotId")?.toIntOrNull() ?: (i + 1)
                FilamentSlotState(
                    index = id,
                    unit = 0,
                    loaded = text("hasFilament")?.let { it == "1" || it.equals("true", ignoreCase = true) } ?: false,
                    type = text("materialName")?.ifBlank { null },
                    colour = text("materialColor")?.ifBlank { null }?.uppercase(),
                )
            }
        }

        /** The station mapping the upload carries, as the desktop's send dialog writes it. */
        fun materialMappings(mapping: Map<Int, Int>, slots: List<FilamentSlotState>, filamentColours: Map<Int, String> = emptyMap()): List<JsonObject> =
            mapping.entries.sortedBy { it.key }.mapNotNull { (filament, slotId) ->
                val slot = slots.firstOrNull { it.index == slotId } ?: return@mapNotNull null
                buildJsonObject {
                    put("toolId", filament)
                    put("slotId", slotId)
                    put("materialName", slot.type.orEmpty())
                    put("toolMaterialColor", filamentColours[filament] ?: slot.colour.orEmpty())
                    put("slotMaterialColor", slot.colour.orEmpty())
                }
            }

        /** Letters, digits, '.', '_' and '-' only, as the printer takes names. */
        fun safeName(path: String, fallbackExtension: String): String {
            val base = path.substringAfterLast('/').ifEmpty { "print.$fallbackExtension" }
            return base.map { if (it.isLetterOrDigit() && it.code < 128 || it in "._-") it else '_' }.joinToString("")
        }
    }
}
