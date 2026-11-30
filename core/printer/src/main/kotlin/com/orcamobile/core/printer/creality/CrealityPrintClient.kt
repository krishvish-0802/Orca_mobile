package com.orcamobile.core.printer.creality

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.encodeQuery
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Creality's K1 and K2 series, as desktop OrcaSlicer's CrealityPrint class
 * (src/slic3r/Utils/CrealityPrint.cpp): `info` (with the token as a bearer, if
 * set) to test and learn the model; `upload/<file>` to send; and, to print, a
 * `set opGcodeFile` command over the WebSocket on port 9999 naming the file
 * where the model keeps G-code.
 *
 * Mapping filaments to the CFS comes with the filament mapping work; until then
 * a CFS printer starts from its spool holder, as the desktop does without a mapping.
 */
internal class CrealityPrintClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val token = config.apiKey?.ifBlank { null }

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val model = withNetworkRetries(baseUrl.host) { model() }
        PrintHostInfo(listOfNotNull("Creality", model?.let { CFS_MODELS[it] ?: it }).joinToString(" "))
    }

    /** The printer's model code from `info` (F008, K1C…); null when it doesn't say. */
    private suspend fun model(): String? {
        val body = http.newCall(authorized(Request.Builder().url(baseUrl.resolve("info")!!)).get().build()).await().bodyOrThrow()
        return runCatching { ((Json.parseToJsonElement(body) as JsonObject)["model"] as JsonPrimitive).contentOrNull }.getOrNull()
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val model = runCatching { model() }.getOrNull()
        val multiColour = model in CFS_MODELS
        val fileName = safeName(remoteName.substringAfterLast('/'))
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            if (!multiColour) addFormDataPart("path", remoteName.substringBeforeLast('/', ""))
            addFormDataPart("file", fileName, ProgressRequestBody(File(localPath), onProgress))
        }.build()
        val request = authorized(Request.Builder().url(baseUrl.resolve("upload/${encodeQuery(fileName)}")!!)).post(form).build()
        http.newCall(request).await().bodyOrThrow()
        if (startPrint) start(startCommand(model, fileName, multiColour))
    }

    /** Sends [command] over the printer's WebSocket and gives it a moment to answer (K1 firmware closes it at once instead). */
    private suspend fun start(command: String) {
        val opened = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Unit>()
        val socket = http.newWebSocket(
            Request.Builder().url("ws://${baseUrl.host}:$WEBSOCKET_PORT/").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.complete(Unit)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    answered.complete(Unit)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    answered.complete(Unit)
                    webSocket.close(code, null)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    opened.completeExceptionally(IOException("Couldn't reach the printer to start the print: ${t.message}", t))
                    answered.complete(Unit)
                }
            },
        )
        try {
            withTimeoutOrNull(CONNECT_MILLIS) { opened.await() } ?: throw IOException("The printer didn't answer in time to start the print")
            if (!socket.send(command)) throw IOException("Couldn't send the start command to the printer")
            withTimeoutOrNull(REPLY_MILLIS) { answered.await() }
        } finally {
            socket.close(1000, null)
        }
    }

    private fun authorized(builder: Request.Builder) = if (token == null) builder else builder.header("Authorization", "Bearer $token")

    internal companion object {
        private const val WEBSOCKET_PORT = 9999
        private const val CONNECT_MILLIS = 5_000L
        private const val REPLY_MILLIS = 3_000L

        /** Models with a CFS, by their `info` code, with their names. */
        val CFS_MODELS = mapOf(
            "F008" to "K2 Plus", "F012" to "K2 Pro", "F016" to "K2 SE", "F021" to "K2", "F022" to "SPARKX i7",
            "K1" to "K1", "K1 Max" to "K1 Max", "K1 Max_CFS-C" to "K1 Max_CFS-C", "K1 SE" to "K1 SE", "K1 SE_CFS-C" to "K1 SE_CFS-C",
            "K1C" to "K1C", "K1C_CFS-C" to "K1C_CFS-C", "K1_CFS-C" to "K1_CFS-C",
        )

        /** Models whose firmware keeps G-code under /usr/data; the rest use /mnt/UDISK. */
        private val USR_DATA_MODELS = setOf(
            "F001", "F002", "F003", "F004", "F005", "F016",
            "K1", "K1 Max", "K1 Max_CFS-C", "K1 SE", "K1 SE_CFS-C", "K1C", "K1C_CFS-C", "K1_CFS-C",
        )

        /** Spaces become underscores, as the desktop sends names. */
        fun safeName(name: String) = name.replace(' ', '_')

        /** The `set opGcodeFile` command for [fileName], where [model] keeps G-code. */
        fun startCommand(model: String?, fileName: String, multiColour: Boolean): String {
            val root = if (model in USR_DATA_MODELS) "/usr/data" else "/mnt/UDISK"
            return buildJsonObject {
                put("method", "set")
                putJsonObject("params") {
                    put("opGcodeFile", "printprt:$root/printer_data/gcodes/$fileName")
                    if (multiColour) put("enableSelfTest", 0)
                }
            }.toString()
        }
    }
}
