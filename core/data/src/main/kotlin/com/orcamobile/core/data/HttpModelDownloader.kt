package com.orcamobile.core.data

import android.content.Context
import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.discover.DownloadBlocked
import com.orcamobile.core.domain.discover.DownloadedModels
import com.orcamobile.core.domain.discover.ModelDownload
import com.orcamobile.core.domain.discover.ModelDownloader
import com.orcamobile.core.domain.discover.ModelFiles
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Downloads models from the model sites into app storage, with the browser's
 * session, as desktop OrcaSlicer's Downloader does from their "Open in …"
 * buttons. An archive ("download all") is unpacked to its model files; a 3MF
 * sent without its extension is recognised by its contents.
 */
@Singleton
class HttpModelDownloader internal constructor(
    private val storage: File,
    private val http: OkHttpClient,
    private val dispatchers: CoroutineDispatchers,
) : ModelDownloader {

    @Inject
    constructor(@ApplicationContext context: Context, dispatchers: CoroutineDispatchers) : this(
        File(context.filesDir, "models/downloads"),
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build(),
        dispatchers,
    )

    override suspend fun download(request: ModelDownload, onProgress: (Long, Long) -> Unit): Result<DownloadedModels> =
        withContext(dispatchers.io) {
            runCatching {
                val call = http.newCall(
                    Request.Builder().url(request.url).apply {
                        request.cookies?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                        request.userAgent?.let { header("User-Agent", it) }
                        request.referer?.let { header("Referer", it) }
                        header("Accept", "*/*")
                    }.build(),
                )
                runInterruptible { call.execute() }.use { response ->
                    check(response)
                    val name = ModelFiles.nameFromDisposition(response.header("Content-Disposition"))
                        ?: ModelFiles.nameFromDisposition(request.disposition)
                        ?: ModelFiles.nameFromUrl(response.request.url.toString())
                        ?: "model"
                    val temp = File(storage.apply { mkdirs() }, ".download-${System.nanoTime()}")
                    try {
                        val body = response.body ?: throw IOException("The site sent no file")
                        val total = body.contentLength()
                        body.byteStream().use { input ->
                            temp.outputStream().use { output ->
                                val buffer = ByteArray(BUFFER_BYTES)
                                var done = 0L
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    done += read
                                    onProgress(done, total)
                                }
                            }
                        }
                        finish(name, temp)
                    } finally {
                        temp.delete()
                    }
                }
            }
        }

    override suspend fun store(name: String, bytes: ByteArray): Result<DownloadedModels> = withContext(dispatchers.io) {
        runCatching {
            val temp = File(storage.apply { mkdirs() }, ".download-${System.nanoTime()}")
            try {
                temp.writeBytes(bytes)
                finish(ModelFiles.clean(name) ?: "model", temp)
            } finally {
                temp.delete()
            }
        }
    }

    /** The site's answer, unless it isn't the file: a bot check, an error, or a web page (a sign-in, say). */
    private fun check(response: Response) {
        val html = response.header("Content-Type").orEmpty().startsWith("text/html", ignoreCase = true)
        if (!response.isSuccessful) {
            val challenged = response.header("cf-mitigated") != null ||
                (response.code in setOf(403, 429, 503) && response.header("Server").orEmpty().contains("cloudflare", ignoreCase = true) && html)
            if (challenged) throw DownloadBlocked("The site asked for a browser check")
            throw IOException("The site answered ${response.code} for the download")
        }
        if (html) throw IOException("The site sent a web page instead of the file. Sign in to the site in Discover, then try again.")
    }

    /** The downloaded [file] named [name]: kept if it's a model, unpacked if it's an archive of them. */
    private fun finish(name: String, file: File): DownloadedModels {
        val stamp = System.currentTimeMillis()
        val zip = isZip(file)
        if (ModelFiles.isModel(name)) return DownloadedModels(name, listOf(keep(file, File(storage, "${stamp}_$name"))))
        if (zip && is3mf(file)) {
            val named = "${name.substringBeforeLast('.', name)}.3mf"
            return DownloadedModels(named, listOf(keep(file, File(storage, "${stamp}_$named"))))
        }
        if (!zip) throw IOException("$name isn't a model the app opens (${ModelFiles.MODEL_EXTENSIONS.joinToString { it.uppercase() }})")

        val folder = File(storage, "${stamp}_${name.substringBeforeLast('.', name)}").apply { mkdirs() }
        val files = mutableListOf<String>()
        ZipFile(file).use { archive ->
            val entries = archive.entries().toList()
            val wanted = ModelFiles.modelEntries(entries.map { it.name }).toSet()
            var written = 0L
            for (entry in entries) {
                if (entry.name !in wanted) continue
                // Flattened, with a name of its own: nothing outside the folder.
                val base = ModelFiles.clean(entry.name) ?: continue
                var target = File(folder, base)
                var n = 1
                while (target.exists()) target = File(folder, "${base.substringBeforeLast('.')} (${n++}).${ModelFiles.extension(base)}")
                archive.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > MAX_UNPACKED_BYTES) throw IOException("$name unpacks to more than ${MAX_UNPACKED_BYTES shr 30} GB")
                            output.write(buffer, 0, read)
                        }
                    }
                }
                files += target.absolutePath
            }
        }
        if (files.isEmpty()) {
            folder.deleteRecursively()
            throw IOException("$name has no model files the app opens")
        }
        return DownloadedModels(name, files)
    }

    private fun keep(file: File, target: File): String {
        if (!file.renameTo(target)) file.copyTo(target, overwrite = true)
        return target.absolutePath
    }

    private fun isZip(file: File): Boolean = file.length() >= 4 && file.inputStream().use { input ->
        val head = ByteArray(4)
        input.read(head) == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()
    }

    /** A 3MF is a zip with its model at 3D/3dmodel.model. */
    private fun is3mf(file: File): Boolean = runCatching {
        ZipFile(file).use { zip -> zip.entries().asSequence().any { it.name.equals("3D/3dmodel.model", ignoreCase = true) } }
    }.getOrDefault(false)

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_UNPACKED_BYTES = 2L shl 30
    }
}
