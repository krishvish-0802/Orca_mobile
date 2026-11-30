package com.orcamobile.core.printer.ultimaker

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.domain.printer.PrintHostPairing
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withDigest
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.IOException
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * UltiMaker S-series printers through their local API (`/api/v1`), as desktop
 * OrcaSlicer's UltiMaker class (src/slic3r/Utils/UltiMaker.cpp): the printer
 * grants an id and key ([PrintHostConfig.user], [PrintHostConfig.password]) when
 * someone confirms on its screen, and signs requests with them by HTTP Digest.
 * A job is sent by `POST api/v1/print_job`, which prints it: these printers keep
 * no files to start later.
 */
internal class UltiMakerClient(private val config: PrintHostConfig, http: OkHttpClient) : PrintHostClient, PrintHostPairing {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val plain = http
    private val http = http.withDigest(config.user, config.password)
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val variant = withNetworkRetries(baseUrl.host) { get(plain, "api/v1/system/variant") }.trim().trim('"')
        val id = config.user?.ifBlank { null } ?: throw IOException("Error: No authentication credentials found! Ask the printer for access first.")
        when (authStatus(id)) {
            "authorized" -> get(http, "api/v1/auth/verify")
            "unknown" -> throw IOException("Waiting for the printer to grant access: confirm on its screen")
            else -> throw IOException("Invalid authentication credentials")
        }
        PrintHostInfo("UltiMaker $variant")
    }

    /** `api/v1/auth/check/<id>`: authorized, unauthorized or unknown (not yet answered on the printer). */
    private suspend fun authStatus(id: String): String {
        val body = get(plain, "api/v1/auth/check/$id")
        return ((json.parseToJsonElement(body) as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull ?: "unknown"
    }

    /**
     * Asks the printer for an id and key (`api/v1/auth/request`), then waits up
     * to [timeoutMillis] for someone to allow it on the printer's screen.
     */
    override suspend fun pair(timeoutMillis: Long): Result<PrintHostConfig> = runCatching {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("application", APPLICATION)
            .addFormDataPart("user", APPLICATION)
            .addFormDataPart(APPLICATION, APPLICATION)
            .build()
        val body = plain.newCall(Request.Builder().url(baseUrl.resolve("api/v1/auth/request")!!).post(form).build()).await().bodyOrThrow()
        val granted = json.parseToJsonElement(body) as? JsonObject
        val id = (granted?.get("id") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val key = (granted?.get("key") as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (id.isEmpty() || key.isEmpty()) throw IOException("ERROR: Either ID or KEY is empty. ID=$id KEY=$key")
        val deadline = System.currentTimeMillis() + timeoutMillis
        var status = authStatus(id)
        while (status != "authorized") {
            if (status == "unauthorized") throw IOException("The printer refused access")
            if (System.currentTimeMillis() > deadline) throw IOException("Nobody allowed access on the printer's screen in time")
            delay(PAIRING_POLL_MILLIS)
            status = authStatus(id)
        }
        config.copy(user = id, password = key)
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val file = withContext(Dispatchers.IO) { GriffinHeader.compatible(File(localPath)) }
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("jobname", remoteName)
            .addFormDataPart("file", remoteName, ProgressRequestBody(file, onProgress))
            .build()
        try {
            http.newCall(Request.Builder().url(baseUrl.resolve("api/v1/print_job")!!).post(form).build()).await().bodyOrThrow()
        } finally {
            if (file.absolutePath != File(localPath).absolutePath) file.delete()
        }
        Unit
    }

    private suspend fun get(client: OkHttpClient, path: String): String =
        client.newCall(Request.Builder().url(baseUrl.resolve(path)!!).get().build()).await().bodyOrThrow()

    private companion object {
        const val APPLICATION = "OrcaSlicer"
        const val PAIRING_POLL_MILLIS = 2_000L
    }
}

/**
 * The G-code header UltiMaker's firmware (Griffin) reads, made safe for it as the
 * desktop's makeGriffinCompatible does: from `;START_OF_HEADER` on, the
 * "generated by" line's colons become dashes (more than one colon on a line
 * crashes it) and `;PRINT.TIME:` gets the total seconds of the estimate.
 */
internal object GriffinHeader {
    private const val START = ";START_OF_HEADER"
    private const val GENERATED = "; generated by OrcaSlicer"
    private const val PRINT_TIME = ";PRINT.TIME:"
    private const val ESTIMATE = "; estimated printing time (normal mode) ="

    /** A temporary copy of [file] made compatible, or [file] itself when it has no Griffin header. */
    fun compatible(file: File): File {
        val lines = file.readLines()
        val start = lines.indexOfFirst { it.startsWith(START) }
        // The desktop writes nothing in this case; sending the file unchanged is safer.
        if (start < 0) return file
        val seconds = printSeconds(lines)
        val out = File.createTempFile("griffin", ".gcode", file.parentFile)
        out.bufferedWriter().use { writer ->
            for (line in lines.subList(start, lines.size)) {
                val fixed = when {
                    line.startsWith(GENERATED) -> line.replace(':', '-')
                    line.startsWith(PRINT_TIME) -> PRINT_TIME + seconds
                    else -> line
                }
                writer.write(fixed)
                writer.write("\n")
            }
        }
        return out
    }

    /** `; estimated printing time (normal mode) = 1h 2m 3s` → 3723; 0 when missing. */
    fun printSeconds(lines: List<String>): Int {
        val line = lines.firstOrNull { it.startsWith(ESTIMATE) } ?: return 0
        val text = line.substringAfter('=')
        fun part(unit: Char) = Regex("""(\d+)$unit""").find(text)?.groupValues?.get(1)?.toInt() ?: 0
        return part('d') * 86_400 + part('h') * 3_600 + part('m') * 60 + part('s')
    }
}
