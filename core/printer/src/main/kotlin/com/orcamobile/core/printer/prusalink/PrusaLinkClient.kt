package com.orcamobile.core.printer.prusalink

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
import com.orcamobile.core.printer.http.withDigest
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Prusa printers' PrusaLink, as desktop OrcaSlicer's PrusaLink class
 * (src/slic3r/Utils/OctoPrint.cpp): `api/version` to test (its text must
 * start with "PrusaLink" or "OctoPrint"); uploads by `PUT api/v1/files/<storage>/<path>`
 * where it says `capabilities.upload-by-put`, else the OctoPrint-style POST.
 * Signs in with the API key, or with the user and password by HTTP Digest.
 */
internal class PrusaLinkClient(config: PrintHostConfig, http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)
    private val key = config.apiKey
    private val http = http.withDigest(config.user, config.password)
    private val json = Json { ignoreUnknownKeys = true }

    private data class Version(val text: String, val uploadByPut: Boolean)

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        PrintHostInfo(withNetworkRetries(baseUrl.host) { version() }.text)
    }

    private suspend fun version(): Version {
        val body = get("api/version")
        val version = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: throw IOException("Could not parse server response.")
        if (version["api"] == null) throw IOException("The host answered but does not look like PrusaLink (no api version)")
        val text = (version["text"] as? JsonPrimitive)?.contentOrNull
        if (text == null || !(text.startsWith("PrusaLink") || text.startsWith("OctoPrint"))) {
            throw IOException("Mismatched type of print host: ${text ?: "OctoPrint"}")
        }
        val put = ((version["capabilities"] as? JsonObject)?.get("upload-by-put") as? JsonPrimitive)?.booleanOrNull == true
        return Version(text, put)
    }

    /** The first storage that can take the file (`api/v1/storage`), as the desktop picks when there's one choice; null where the printer doesn't say. */
    private suspend fun storage(): String? = runCatching {
        val list = (json.parseToJsonElement(get("api/v1/storage")) as? JsonObject)?.get("storage_list") as? JsonArray
        list.orEmpty().filterIsInstance<JsonObject>().firstOrNull { entry ->
            fun flag(name: String) = (entry[name] as? JsonPrimitive)?.booleanOrNull
            val available = flag("available") ?: true
            val readOnly = flag("read_only") ?: flag("ro") ?: false
            val free = (entry["free_space"] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() } ?: 1L
            available && !readOnly && free > 0
        }?.let { (it["path"] as? JsonPrimitive)?.contentOrNull }
    }.getOrNull()

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val version = version()
        val file = File(localPath)
        val storage = (storage() ?: "/local").let { if (it.startsWith('/')) it else "/$it" }
        val request = if (version.uploadByPut) {
            val url = baseUrl.resolve("api/v1/files$storage/${encodePathSegments(remoteName)}")!!
            Request.Builder().url(url).apiKey(key)
                .header("Content-Type", "text/x.gcode")
                .header("Overwrite", "?1")
                // PrusaLink once took any value as true: the header goes only when printing.
                .apply { if (startPrint) header("Print-After-Upload", "?1") }
                .put(ProgressRequestBody(file, onProgress, GCODE))
                .build()
        } else {
            val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("print", startPrint.toString())
                .addFormDataPart("path", remoteName.substringBeforeLast('/', ""))
                .addFormDataPart("file", remoteName.substringAfterLast('/'), ProgressRequestBody(file, onProgress))
                .build()
            Request.Builder().url(baseUrl.resolve("api/files$storage")!!).apiKey(key).post(form).build()
        }
        http.newCall(request).await().bodyOrThrow()
        Unit
    }

    private suspend fun get(path: String): String =
        http.newCall(Request.Builder().url(baseUrl.resolve(path)!!).apiKey(key).get().build()).await().bodyOrThrow()

    private companion object {
        val GCODE = "text/x.gcode".toMediaType()
    }
}
