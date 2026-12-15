package com.orcamobile.core.printer.elegoo

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.http.apiKey
import com.orcamobile.core.printer.http.await
import com.orcamobile.core.printer.http.bodyOrThrow
import com.orcamobile.core.printer.http.normalizeBaseUrl
import com.orcamobile.core.printer.http.withNetworkRetries
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * Elegoo Centauri Carbon over ElegooLink, as desktop OrcaSlicer's
 * src/slic3r/Utils/ElegooLink.cpp does for it:
 * - test: `GET /`, whose page names ELEGOO;
 * - upload: `POST /uploadFile/upload` in 1 MiB parts, each with the file's MD5,
 *   an upload id, its offset and the total size; the printer answers code `000000`;
 * - start: an SDCP start-print command over the printer's WebSocket ([SdcpSession]).
 *
 * The Centauri Carbon 2 uses a different API (token, `/system/info`, `/upload`)
 * and is not covered yet.
 */
internal class ElegooLinkClient(
    config: PrintHostConfig,
    private val http: OkHttpClient,
    private val sdcpPort: Int = SDCP_PORT,
    /** Pause before each SDCP step, as desktop OrcaSlicer waits; tests shorten it. */
    private val sdcpSettleMillis: Long = 1_000L,
    /** How long a part's answer may take. */
    private val partAnswerMillis: Long = PART_ANSWER_MILLIS,
    /** The pause before a dropped part is sent again, longer each time; tests shorten it. */
    private val retryPauseMillis: Long = 2_000L,
) : PrintHostClient {
    private val baseUrl: HttpUrl = normalizeBaseUrl(config.baseUrl)

    // The printer may answer a part, the last above all, well after receiving it
    // (desktop OrcaSlicer's upload has no overall limit).
    private val uploads = http.newBuilder().readTimeout(partAnswerMillis, TimeUnit.MILLISECONDS).build()
    private val apiKey = config.apiKey
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun testConnection(): Result<PrintHostInfo> = runCatching {
        val request = Request.Builder().url(baseUrl).apiKey(apiKey).get().build()
        val page = withNetworkRetries(baseUrl.host) { http.newCall(request).await().bodyOrThrow() }
        if (!page.contains("elegoo", ignoreCase = true)) {
            throw IOException("The host answered but is not an Elegoo printer (ElegooLink not detected)")
        }
        PrintHostInfo("Elegoo printer (ElegooLink)")
    }

    override suspend fun upload(
        localPath: String,
        remoteName: String,
        startPrint: Boolean,
        options: PrintStartOptions,
        onProgress: (sent: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        val file = File(localPath)
        val total = file.length()
        val md5 = md5Hex(file)
        val uuid = UUID.randomUUID().toString()
        RandomAccessFile(file, "r").use { input ->
            var offset = 0L
            do {
                val length = minOf(PART_BYTES.toLong(), total - offset).toInt()
                val part = ByteArray(length)
                input.seek(offset)
                input.readFully(part)
                val last = offset + length >= total
                try {
                    uploadPartRetrying(part, md5, uuid, remoteName, offset, total)
                } catch (e: UploadRefused) {
                    throw e
                } catch (e: IOException) {
                    // No answer to the last part: the file may have arrived regardless.
                    if (!last || !arrived(remoteName, total)) throw noAnswer(e, offset, total)
                }
                offset += length
                onProgress(offset, total)
            } while (offset < total)
        }
        if (startPrint) {
            SdcpSession(http, baseUrl.host, sdcpPort).use { it.startPrint(remoteName, options, sdcpSettleMillis) }
        }
    }

    /**
     * A part, sent again at the same offset when the link drops it: away from home, over
     * mobile data and a VPN, one dropped part shouldn't lose the whole upload. Not the last
     * part (the printer checks the whole file then; [arrived] tells), nor a refusal.
     */
    private suspend fun uploadPartRetrying(part: ByteArray, md5: String, uuid: String, name: String, offset: Long, total: Long) {
        val last = offset + part.size >= total
        var attempt = 1
        while (true) {
            try {
                return uploadPart(part, md5, uuid, name, offset, total)
            } catch (e: UploadRefused) {
                throw e
            } catch (e: IOException) {
                if (last || attempt >= PART_TRIES) throw e
                delay(retryPauseMillis * attempt)
                attempt++
            }
        }
    }

    private suspend fun uploadPart(part: ByteArray, md5: String, uuid: String, name: String, offset: Long, total: Long) {
        val form = CurlForm(
            fields = listOf("Check" to "1", "S-File-MD5" to md5, "Offset" to offset.toString(), "Uuid" to uuid, "TotalSize" to total.toString()),
            fileField = "File",
            fileName = name,
            file = part,
        )
        val request = Request.Builder().url(baseUrl.resolve("uploadFile/upload")!!).apiKey(apiKey).header("Accept", "*/*").post(form).build()
        val body = uploads.newCall(request).await().bodyOrThrow()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw IOException("The printer's upload answer could not be read: ${body.take(200)}")
        val code = root["code"]?.jsonPrimitive?.contentOrNull
        if (code != SUCCESS_CODE) {
            val messages = (root["messages"] as? JsonArray).orEmpty().joinToString("; ") { message ->
                val fields = message.jsonObject
                listOfNotNull(fields["field"]?.jsonPrimitive?.contentOrNull, fields["message"]?.jsonPrimitive?.contentOrNull)
                    .joinToString(": ")
            }
            throw UploadRefused("The printer refused the upload (code $code)${if (messages.isBlank()) "" else ": $messages"}")
        }
    }

    /** Whether the printer has [name] whole ([total] bytes), as its file list says. */
    private suspend fun arrived(name: String, total: Long): Boolean = runCatching {
        SdcpSession(http, baseUrl.host, sdcpPort).use { it.storedSize(name) }
    }.getOrNull().let { size -> size != null && (size == total || size < 0) }

    private fun noAnswer(cause: IOException, offset: Long, total: Long): IOException {
        val percent = if (total > 0) offset * 100 / total else 0
        return IOException(
            "The printer stopped answering the upload at $percent% (${cause.message ?: cause.javaClass.simpleName}). " +
                "Check it is on and on the network, then send again.",
            cause,
        )
    }

    /**
     * multipart/form-data laid out as libcurl's form (desktop OrcaSlicer's upload)
     * writes it: each part's Content-Disposition, the file's Content-Type, nothing
     * else. OkHttp's MultipartBody also gives every part a Content-Length header,
     * which the printer may take as part of the data.
     */
    internal class CurlForm(
        private val fields: List<Pair<String, String>>,
        private val fileField: String,
        private val fileName: String,
        private val file: ByteArray,
        private val boundary: String = "------------------------" + UUID.randomUUID().toString().replace("-", "").take(24),
    ) : RequestBody() {
        private val head: ByteArray = buildString {
            for ((name, value) in fields) {
                append("--").append(boundary).append(CRLF)
                append("Content-Disposition: form-data; name=\"").append(name).append('"').append(CRLF)
                append(CRLF).append(value).append(CRLF)
            }
            append("--").append(boundary).append(CRLF)
            append("Content-Disposition: form-data; name=\"").append(fileField).append("\"; filename=\"")
                .append(fileName.replace("\"", "%22")).append('"').append(CRLF)
            append("Content-Type: application/octet-stream").append(CRLF)
            append(CRLF)
        }.toByteArray(Charsets.UTF_8)
        private val tail: ByteArray = "$CRLF--$boundary--$CRLF".toByteArray(Charsets.UTF_8)

        override fun contentType() = "multipart/form-data; boundary=$boundary".toMediaType()

        override fun contentLength() = (head.size + file.size + tail.size).toLong()

        override fun writeTo(sink: BufferedSink) {
            sink.write(head)
            sink.write(file)
            sink.write(tail)
        }

        private companion object {
            const val CRLF = "\r\n"
        }
    }

    /** The printer answered a part with an error: not worth checking whether the file arrived. */
    private class UploadRefused(message: String) : IOException(message)

    internal companion object {
        /** The WebSocket port of the printer's SDCP service. */
        const val SDCP_PORT = 3030

        /** As desktop OrcaSlicer's MAX_UPLOAD_PACKAGE_LENGTH. */
        const val PART_BYTES = 1024 * 1024

        /** Sends of a part the link dropped, before the upload gives up. */
        const val PART_TRIES = 3

        /** A part's answer, the last's included (the printer checks the whole file then). */
        const val PART_ANSWER_MILLIS = 10 * 60_000L
        private const val SUCCESS_CODE = "000000"

        /** Upper-case hex, as the printer compares it. */
        fun md5Hex(file: File): String {
            val digest = MessageDigest.getInstance("MD5")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02X".format(it) }
        }
    }
}
