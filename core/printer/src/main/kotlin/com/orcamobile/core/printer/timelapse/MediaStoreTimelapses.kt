package com.orcamobile.core.printer.timelapse

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.printer.TimelapseStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

/**
 * [TimelapseStore] in the phone's Movies/OM Slicer, where the gallery finds them. Downloaded
 * with the printer client (so over the home Wi-Fi, or a VPN away from home); the entry stays
 * hidden until the video is whole, and goes if the download fails.
 */
@Singleton
internal class MediaStoreTimelapses @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val dispatchers: CoroutineDispatchers,
) : TimelapseStore {

    override suspend fun save(url: String, title: String, onProgress: (Float?) -> Unit): Result<String> =
        withContext(dispatchers.io) {
            runCatching {
                val resolver = context.contentResolver
                val entry = resolver.insert(MOVIES, ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, videoFileName(title))
                    put(MediaStore.Video.Media.MIME_TYPE, MP4)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }) ?: throw IOException("The phone wouldn't make room for the video")
                try {
                    download(url, resolver, entry, onProgress)
                    resolver.update(entry, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                } catch (e: Throwable) {
                    runCatching { resolver.delete(entry, null, null) }
                    throw e
                }
                entry.toString()
            }
        }

    private suspend fun download(url: String, resolver: ContentResolver, entry: Uri, onProgress: (Float?) -> Unit) {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("The printer answered the download with HTTP ${response.code}")
            val body = response.body ?: throw IOException("The printer sent no video")
            val total = body.contentLength().takeIf { it > 0 }
            val output = resolver.openOutputStream(entry) ?: throw IOException("The phone wouldn't open the video to write")
            var read = 0L
            output.use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        read += count
                        onProgress(total?.let { read.toFloat() / it })
                    }
                }
            }
            if (total != null && read != total) throw IOException("The download stopped early")
        }
    }

    companion object {
        // Looked up when first saving: Android's, not there in plain unit tests.
        private val MOVIES: Uri by lazy { MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) }
        private const val FOLDER = "OM Slicer"
        private const val MP4 = "video/mp4"
        private const val BUFFER_BYTES = 64 * 1024

        /** [title] as a file name: no characters a file system refuses, and .mp4. */
        fun videoFileName(title: String): String {
            val clean = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifBlank { "Timelapse" }
            return "${clean.take(MAX_NAME)}.mp4"
        }

        private const val MAX_NAME = 120
    }
}
