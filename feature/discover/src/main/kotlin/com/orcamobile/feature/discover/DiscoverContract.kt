package com.orcamobile.feature.discover

import androidx.annotation.StringRes
import com.orcamobile.core.domain.discover.ModelDownload

/** The model sites, each in its own browser so both keep their place and sign-in. */
enum class ModelSite(val home: String, @StringRes val label: Int) {
    MAKERWORLD("https://makerworld.com/", R.string.discover_makerworld),
    PRINTABLES("https://www.printables.com/", R.string.discover_printables),
}

/** A download in progress: its name once known, and how far it is (null while the size is unknown). */
data class DownloadProgress(val label: String, val fraction: Float? = null)

/** A downloaded model waiting to go on the plate; ticked ones go together. */
data class TrayModel(val path: String, val name: String, val selected: Boolean = true)

/** A MakerWorld model's print profiles, to pick one 3MF from. */
data class ProfileChoice(val origin: String, val profiles: List<PrintProfile>)

/** Everything the Discover screen renders. Produced only by [DiscoverViewModel]. */
data class DiscoverUiState(
    val site: ModelSite = ModelSite.MAKERWORLD,
    val download: DownloadProgress? = null,
    /** Models downloaded this visit, to open together. */
    val tray: List<TrayModel> = emptyList(),
    val trayShown: Boolean = false,
    /** Looking up the model's print profiles. */
    val loadingProfiles: Boolean = false,
    val profiles: ProfileChoice? = null,
    /** A site whose cookie question covers the page but can't be seen: asked here instead. */
    val consent: ModelSite? = null,
    val error: String? = null,
) {
    val selected get() = tray.filter { it.selected }
}

sealed interface DiscoverIntent {
    data class SelectSite(val site: ModelSite) : DiscoverIntent

    /** A file the page started downloading (with the browser's session). */
    data class Download(val request: ModelDownload) : DiscoverIntent

    /** An "Open in …" link that names no file. */
    data object UnreadableLink : DiscoverIntent

    /** A file the page fetched itself (a blob, or past a bot check). */
    data class PageFetched(val name: String, val bytes: ByteArray) : DiscoverIntent

    data class PageFetchFailed(val message: String) : DiscoverIntent

    data class ToggleModel(val path: String) : DiscoverIntent

    data class RemoveModel(val path: String) : DiscoverIntent

    data class ShowTray(val shown: Boolean) : DiscoverIntent

    /** The ticked models, on one plate. */
    data object OpenOnPlate : DiscoverIntent

    /** The MakerWorld model page at [origin] is model [model]: list its print profiles. */
    data class FindProfiles(val origin: String, val model: Long) : DiscoverIntent

    /** The page's answer for the profiles (or why there was none). */
    data class ProfilesAnswered(val origin: String, val answer: Result<String>) : DiscoverIntent

    data class ChooseProfile(val profile: PrintProfile) : DiscoverIntent

    data object DismissProfiles : DiscoverIntent

    /** [site]'s cookie question is up but can't be seen. */
    data class ConsentStuck(val site: ModelSite) : DiscoverIntent

    /** The cookie question was answered (accept all, or reject the non-essential). */
    data class AnswerConsent(val accept: Boolean) : DiscoverIntent

    data object Cancel : DiscoverIntent

    data object DismissError : DiscoverIntent
}

sealed interface DiscoverEvent {
    /** Open [paths] together on the plate. */
    data class OpenModels(val paths: List<String>) : DiscoverEvent

    /**
     * The site wants a browser check for [url]: fetch it from the page, which
     * has passed one, and hand the bytes back as [DiscoverIntent.PageFetched].
     */
    data class FetchInPage(val url: String, val name: String) : DiscoverEvent

    /** Ask the page for [url] (the site's API, signed in) and answer with [DiscoverIntent.ProfilesAnswered]. */
    data class AskPage(val origin: String, val url: String) : DiscoverEvent

    /** Ask the page for a profile's 3MF link at [url], then download the file it names. */
    data class FetchProfileFile(val url: String, val title: String) : DiscoverEvent

    /** Answer [site]'s cookie question in its page. */
    data class AnswerConsent(val site: ModelSite, val accept: Boolean) : DiscoverEvent
}
