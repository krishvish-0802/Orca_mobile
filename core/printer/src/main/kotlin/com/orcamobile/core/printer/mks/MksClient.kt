package com.orcamobile.core.printer.mks

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.TcpConsole
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.encodeQuery
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Makerbase MKS Wi-Fi modules, as desktop OrcaSlicer's MKS class
 * (src/slic3r/Utils/MKS.cpp): G-code over TCP port 8080 (`M105` to test,
 * `M23` and `M24` to print) and the file posted to `upload?X-Filename=`.
 */
internal class MksClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val console = TcpConsole(baseUrl.host, CONSOLE_PORT, http.socketFactory)

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val answer = withNetworkRetries(baseUrl.host) { console.run(listOf(TcpConsole.Message.Command("M105"))) }
        PrintHostInfo(listOf("MKS Wi-Fi", answer.firstOrNull().orEmpty()).filter { it.isNotBlank() }.joinToString(": "))
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val url = baseUrl.resolve("upload?X-Filename=${encodeQuery(remoteName)}")!!
        val body = http.newCall(Request.Builder().url(url).post(ProgressRequestBody(File(localPath), onProgress)).build()).await().bodyOrThrow()
        val err = runCatching { ((Json.parseToJsonElement(body) as JsonObject)["err"] as JsonPrimitive).intOrNull }.getOrNull()
        if (err != 0) throw IOException("Unknown error occurred${if (body.isBlank()) "" else ": ${body.take(200)}"}")
        if (startPrint) {
            // The firmware doesn't take G-code right after an upload, as the desktop found.
            delay(START_DELAY_MILLIS)
            console.run(listOf(TcpConsole.Message.Command("M23 $remoteName"), TcpConsole.Message.Command("M24")))
        }
    }

    private companion object {
        const val CONSOLE_PORT = 8080
        const val START_DELAY_MILLIS = 1_500L
    }
}
