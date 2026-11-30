package com.orcamobile.core.printer.esp3d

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
import kotlinx.coroutines.delay
import java.io.File
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * ESP3D Wi-Fi boards, as desktop OrcaSlicer's ESP3D class (src/slic3r/Utils/ESP3D.cpp):
 * G-code through `command?plain=` (`M105` to test, `M23` and `M24` to print) and
 * the file posted to `upload_serial` under an 8.3 name, which is all the
 * printer's SD card firmware takes.
 */
internal class Esp3dClient(config: PrintHostConfig, private val http: OkHttpClient) : PrintHostClient {
    private val baseUrl = normalizeBaseUrl(config.baseUrl)

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        withNetworkRetries(baseUrl.host) { command("M105") }
        PrintHostInfo("ESP3D")
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val name = shortName(remoteName)
        val total = File(localPath).length()
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            // The last byte is reported only once the board has answered: it can be slow to.
            .addFormDataPart("file", name, ProgressRequestBody(File(localPath), { sent, all -> onProgress(minOf(sent, all - 1), all) }))
            .build()
        http.newCall(Request.Builder().url(baseUrl.resolve("upload_serial")!!).header("Connection", "keep-alive").post(form).build()).await().bodyOrThrow()
        onProgress(total, total)
        if (startPrint) {
            // The board holds the serial line during an SD transfer, and the firmware needs a moment.
            delay(START_DELAY_MILLIS)
            command("M23 $name")
            command("M24")
        }
    }

    private suspend fun command(gcode: String): String =
        http.newCall(Request.Builder().url(baseUrl.resolve("command?plain=${encodeQuery(gcode)}")!!).get().build()).await().bodyOrThrow()

    internal companion object {
        private const val START_DELAY_MILLIS = 1_500L

        /** 8.3: the first eight characters of the name and three of the extension. */
        fun shortName(path: String): String {
            val file = path.substringAfterLast('/')
            val stem = file.substringBeforeLast('.', file).take(8)
            val extension = if ('.' in file) file.substringAfterLast('.').take(3) else ""
            return if (extension.isEmpty()) stem else "$stem.$extension"
        }
    }
}
