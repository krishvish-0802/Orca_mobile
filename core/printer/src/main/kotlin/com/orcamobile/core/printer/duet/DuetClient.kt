package com.orcamobile.core.printer.duet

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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Duet boards, as desktop OrcaSlicer's Duet class (src/slic3r/Utils/Duet.cpp):
 * RepRapFirmware's own HTTP API (`rr_connect` with the board password, "reprap"
 * when none; `rr_upload`; `rr_gcode`), or, where that fails, the
 * DuetSoftwareFramework's on a single-board computer (`machine/...`).
 * A print starts with `M32 "0:/gcodes/<file>"`.
 */
internal class DuetClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val password = config.password?.ifEmpty { null } ?: config.apiKey?.ifEmpty { null } ?: DEFAULT_PASSWORD
    private val json = Json { ignoreUnknownKeys = true }

    private enum class Kind { RRF, DSF }

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val kind = withNetworkRetries(baseUrl.host) { connect() }
        disconnect(kind)
        PrintHostInfo(if (kind == Kind.RRF) "Duet (RepRapFirmware)" else "Duet (DuetSoftwareFramework)")
    }

    /** `rr_connect`, or the DSF's `machine/status` when that fails. */
    private suspend fun connect(): Kind {
        val rrf = runCatching { get("rr_connect?password=${encodeQuery(password)}&${timestamp()}") }
        val body = rrf.getOrElse { first ->
            runCatching { get("machine/status") }.getOrElse { throw first }
            return Kind.DSF
        }
        return when (errorCode(body)) {
            0 -> Kind.RRF
            1 -> throw IOException("Wrong password")
            2 -> throw IOException("Could not get resources to create a new connection")
            else -> throw IOException("Unknown error occurred")
        }
    }

    /** RepRapFirmware ends the session (it would time out anyway). */
    private suspend fun disconnect(kind: Kind) {
        if (kind == Kind.RRF) runCatching { get("rr_disconnect") }
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val kind = connect()
        try {
            val body = ProgressRequestBody(File(localPath), onProgress)
            val request = when (kind) {
                Kind.DSF -> Request.Builder().url(baseUrl.resolve("machine/file/gcodes/${encodeQuery(remoteName)}")!!).put(body)
                Kind.RRF -> Request.Builder().url(baseUrl.resolve("rr_upload?name=0:/gcodes/${encodeQuery(remoteName)}&${timestamp()}")!!).post(body)
            }.build()
            val response = http.newCall(request).await()
            val status = response.code
            val text = response.bodyOrThrow()
            val failed = if (kind == Kind.DSF) status != 201 else errorCode(text) != 0
            if (failed) throw IOException("Unknown error occurred${if (text.isBlank()) "" else ": ${text.take(200)}"}")
            if (startPrint) startPrint(kind, remoteName)
        } finally {
            disconnect(kind)
        }
    }

    private suspend fun startPrint(kind: Kind, file: String) {
        val gcode = "M32 \"0:/gcodes/$file\""
        when (kind) {
            Kind.DSF -> http.newCall(
                Request.Builder().url(baseUrl.resolve("machine/code")!!).post(gcode.toRequestBody(TEXT)).build(),
            ).await().bodyOrThrow()
            Kind.RRF -> get("rr_gcode?gcode=${encodeQuery(gcode)}")
        }
    }

    /** `{"err":N}` → N; anything else is an error too. */
    private fun errorCode(body: String): Int =
        runCatching { ((json.parseToJsonElement(body) as JsonObject)["err"] as JsonPrimitive).intOrNull }.getOrNull() ?: -1

    private suspend fun get(path: String): String = http.newCall(Request.Builder().url(baseUrl.resolve(path)!!).get().build()).await().bodyOrThrow()

    /** RepRapFirmware sets its clock from this. */
    private fun timestamp() = "time=" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))

    private companion object {
        const val DEFAULT_PASSWORD = "reprap"
        val TEXT = "text/plain".toMediaType()
    }
}
