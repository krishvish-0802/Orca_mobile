package com.orcamobile.core.printer.astrobox

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.apiKey
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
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
 * AstroBox, as desktop OrcaSlicer's AstroBox class (src/slic3r/Utils/AstroBox.cpp):
 * OctoPrint's API shape, `api/version` to test and `api/files/local` to send.
 */
internal class AstroBoxClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val key = config.apiKey

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val body = withNetworkRetries(baseUrl.host) { http.newCall(Request.Builder().url(baseUrl.resolve("api/version")!!).apiKey(key).get().build()).await().bodyOrThrow() }
        val version = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: throw IOException("Could not parse server response.")
        if (version["api"] == null) throw IOException("The host answered but does not look like AstroBox (no api version)")
        val text = (version["text"] as? JsonPrimitive)?.contentOrNull
        if (text != null && !text.startsWith("AstroBox")) throw IOException("Mismatched type of print host: $text")
        PrintHostInfo(text ?: "AstroBox")
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        testConnection().getOrThrow()
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("print", startPrint.toString())
            .addFormDataPart("path", remoteName.substringBeforeLast('/', ""))
            .addFormDataPart("file", remoteName.substringAfterLast('/'), ProgressRequestBody(File(localPath), onProgress))
            .build()
        http.newCall(Request.Builder().url(baseUrl.resolve("api/files/local")!!).apiKey(key).post(form).build()).await().bodyOrThrow()
        Unit
    }
}
