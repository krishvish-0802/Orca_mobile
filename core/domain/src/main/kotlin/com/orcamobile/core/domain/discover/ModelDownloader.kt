package com.orcamobile.core.domain.discover

/**
 * A file the embedded model sites asked to download: where from, with the
 * browser's session (its cookies and user agent) so a signed-in download works.
 */
data class ModelDownload(
    val url: String,
    val cookies: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    /** The browser's Content-Disposition, when it had one. */
    val disposition: String? = null,
)

/** What a download gave: the model files in it, stored in the app (an archive's unpacked). */
data class DownloadedModels(val name: String, val files: List<String>)

/** The site answered with a bot check instead of the file: fetch it in the page itself. */
class DownloadBlocked(message: String) : Exception(message)

/** Downloads models for the plate. */
interface ModelDownloader {
    /** [onProgress] gets bytes so far and the total (-1 while unknown). */
    suspend fun download(request: ModelDownload, onProgress: (Long, Long) -> Unit = { _, _ -> }): Result<DownloadedModels>

    /** A file the page itself fetched (a blob, or past a bot check), stored as a download. */
    suspend fun store(name: String, bytes: ByteArray): Result<DownloadedModels>
}
