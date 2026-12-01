package com.orcamobile.core.printer.flashair

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.ProgressRequestBody
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Toshiba FlashAir cards, as desktop OrcaSlicer's FlashAir class
 * (src/slic3r/Utils/FlashAir.cpp): `command.cgi?op=118` says whether uploads
 * are enabled; an upload sets the file time and write-protects the card for the
 * printer's sake, picks the folder, then posts the file to `upload.cgi`.
 * A card can't start a print.
 */
internal class FlashAirClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val enabled = withNetworkRetries(baseUrl.host) { get("command.cgi?op=118") }
        if (!enabled.startsWith("1")) throw IOException("Upload not enabled on FlashAir card.")
        PrintHostInfo("FlashAir, uploads enabled")
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        testConnection().getOrThrow()
        val folder = "/" + remoteName.substringBeforeLast('/', "").trimStart('/')
        expectSuccess(get("upload.cgi?WRITEPROTECT=ON&FTIME=${fatTime(LocalDateTime.now())}"))
        expectSuccess(get("upload.cgi?UPDIR=$folder"))
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", remoteName.substringAfterLast('/'), ProgressRequestBody(File(localPath), onProgress))
            .build()
        expectSuccess(http.newCall(Request.Builder().url(baseUrl.resolve("upload.cgi")!!).post(form).build()).await().bodyOrThrow())
    }

    private fun expectSuccess(body: String) {
        if (!body.contains("SUCCESS", ignoreCase = true)) throw IOException("Unknown error occurred${if (body.isBlank()) "" else ": ${body.take(200)}"}")
    }

    private suspend fun get(path: String): String = http.newCall(Request.Builder().url(baseUrl.resolve(path)!!).get().build()).await().bodyOrThrow()

    internal companion object {
        /** The time in FAT's packed form, as hex: what `upload.cgi?FTIME` takes. */
        fun fatTime(time: LocalDateTime): String {
            val packed = ((time.year - 1980).toLong() shl 25) or (time.monthValue.toLong() shl 21) or (time.dayOfMonth.toLong() shl 16) or
                (time.hour.toLong() shl 11) or (time.minute.toLong() shl 5) or (time.second.toLong() shr 1)
            return "0x" + packed.toString(16)
        }
    }
}
