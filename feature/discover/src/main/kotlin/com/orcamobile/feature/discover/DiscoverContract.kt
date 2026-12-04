package com.orcamobile.feature.discover

import androidx.annotation.StringRes
import com.orcamobile.core.domain.discover.DownloadedModels
import com.orcamobile.core.domain.discover.ModelDownload

/** The model sites, each in its own browser so both keep their place and sign-in. */
enum class ModelSite(val home: String, @StringRes val label: Int) {
    MAKERWORLD("https://makerworld.com/", R.string.discover_makerworld),
    PRINTABLES("https://www.printables.com/", R.string.discover_printables),
}

/** A download in progress: its name once known, and how far it is (null while the size is unknown). */
data class DownloadProgress(val label: String, val fraction: Float? = null)

/** Everything the Discover screen renders. Produced only by [DiscoverViewModel]. */
data class DiscoverUiState(
    val site: ModelSite = ModelSite.MAKERWORLD,
    val download: DownloadProgress? = null,
    /** A download with several models: which to open. */
    val choice: DownloadedModels? = null,
    val error: String? = null,
)

sealed interface DiscoverIntent {
    data class SelectSite(val site: ModelSite) : DiscoverIntent

    /** A file the page started downloading (with the browser's session). */
    data class Download(val request: ModelDownload) : DiscoverIntent

    /** An "Open in …" link that names no file. */
    data object UnreadableLink : DiscoverIntent

    /** A file the page fetched itself (a blob, or past a bot check). */
    data class PageFetched(val name: String, val bytes: ByteArray) : DiscoverIntent

    data class PageFetchFailed(val message: String) : DiscoverIntent

    data class Choose(val path: String) : DiscoverIntent

    data object DismissChoice : DiscoverIntent

    data object Cancel : DiscoverIntent

    data object DismissError : DiscoverIntent
}

sealed interface DiscoverEvent {
    /** Open [path] on the plate. */
    data class OpenModel(val path: String) : DiscoverEvent

    /**
     * The site wants a browser check for [url]: fetch it from the page, which
     * has passed one, and hand the bytes back as [DiscoverIntent.PageFetched].
     */
    data class FetchInPage(val url: String, val name: String) : DiscoverEvent
}
