package com.orcamobile.core.printer.repetier

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.apiKey
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.encodePathSegments
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.IOException
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Repetier-Server, as desktop OrcaSlicer's Repetier class (src/slic3r/Utils/Repetier.cpp):
 * `printer/info` to test (its "software" must be Repetier-Server); a file goes to
 * one of its printers ([PrintHostConfig.device], its slug; the first in
 * `printer/list` when not set), to `printer/job/<slug>` to print it or
 * `printer/model/<slug>` to keep it. Needs Repetier-Server 0.90.0 or later.
 */
internal class RepetierClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val key = config.apiKey
    private val chosen = config.device?.trim()?.ifEmpty { null }

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val info = withNetworkRetries(baseUrl.host) { json("printer/info") } as? JsonObject ?: throw IOException("Could not parse server response.")
        val name = (info["name"] as? JsonPrimitive)?.contentOrNull
        val software = (info["software"] as? JsonPrimitive)?.contentOrNull
        val valid = if (software != null) software == "Repetier-Server" else name?.startsWith("Repetier") ?: true
        if (!valid) throw IOException("Mismatched type of print host: ${software ?: name ?: "Repetier"}")
        PrintHostInfo(listOfNotNull(software ?: name, (info["version"] as? JsonPrimitive)?.contentOrNull, slug().let { "printer $it" }).joinToString(" "))
    }

    /** The printer to send to: the one set, else the server's first. */
    private suspend fun slug(): String = chosen ?: run {
        val list = json("printer/list") as? JsonObject
        val printers = list?.get("data") as? JsonArray
        printers.orEmpty().filterIsInstance<JsonObject>().firstNotNullOfOrNull { (it["slug"] as? JsonPrimitive)?.contentOrNull }
            ?: throw IOException("Repetier-Server lists no printers")
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        testConnection().getOrThrow()
        val slug = encodePathSegments(slug())
        val fileName = remoteName.substringAfterLast('/')
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            if (startPrint) {
                addFormDataPart("name", fileName)
                // Repetier-Server 1.x asks for this to start the job (PrusaSlicer issue 7807).
                addFormDataPart("autostart", "true")
            }
            addFormDataPart("a", "upload")
            addFormDataPart("filename", fileName, ProgressRequestBody(File(localPath), onProgress))
        }.build()
        val path = if (startPrint) "printer/job/$slug" else "printer/model/$slug"
        http.newCall(Request.Builder().url(baseUrl.resolve(path)!!).apiKey(key).post(form).build()).await().bodyOrThrow()
        Unit
    }

    private suspend fun json(path: String) =
        Json.parseToJsonElement(http.newCall(Request.Builder().url(baseUrl.resolve(path)!!).apiKey(key).get().build()).await().bodyOrThrow())
}
