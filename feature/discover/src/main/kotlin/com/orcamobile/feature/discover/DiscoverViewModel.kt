package com.orcamobile.feature.discover

import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orcamobile.core.domain.discover.DownloadBlocked
import com.orcamobile.core.domain.discover.DownloadedModels
import com.orcamobile.core.domain.discover.ModelDownload
import com.orcamobile.core.domain.discover.ModelDownloader
import com.orcamobile.core.domain.discover.ModelFiles
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * MakerWorld and Printables inside the app: what their pages download, or send
 * through an "Open in …" button, is fetched with the browser's session (as
 * desktop OrcaSlicer's Downloader does) into a tray, whose ticked models open
 * together on the plate. On a MakerWorld model page, its print profiles' 3MFs
 * are asked of the site from the signed-in page.
 */
@HiltViewModel
class DiscoverViewModel @Inject constructor(
    private val downloader: ModelDownloader,
) : ViewModel() {

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state.asStateFlow()

    private val _events = Channel<DiscoverEvent>(Channel.BUFFERED)
    val events: Flow<DiscoverEvent> = _events.receiveAsFlow()

    /** Each site's browser history, kept while the screen is away (the plate open, say). */
    val savedPages = mutableMapOf<ModelSite, Bundle>()

    private var job: Job? = null

    fun onIntent(intent: DiscoverIntent) {
        when (intent) {
            is DiscoverIntent.SelectSite -> _state.update { it.copy(site = intent.site) }
            is DiscoverIntent.Download -> download(intent.request)
            DiscoverIntent.UnreadableLink -> fail("This link doesn't name a model file to open.")
            is DiscoverIntent.PageFetched -> store(intent.name, intent.bytes)
            is DiscoverIntent.PageFetchFailed -> fail(intent.message)
            is DiscoverIntent.ToggleModel -> _state.update { state ->
                state.copy(tray = state.tray.map { if (it.path == intent.path) it.copy(selected = !it.selected) else it })
            }
            is DiscoverIntent.RemoveModel -> _state.update { state ->
                val tray = state.tray.filterNot { it.path == intent.path }
                state.copy(tray = tray, trayShown = state.trayShown && tray.isNotEmpty())
            }
            is DiscoverIntent.ShowTray -> _state.update { it.copy(trayShown = intent.shown && it.tray.isNotEmpty()) }
            DiscoverIntent.OpenOnPlate -> openOnPlate()
            is DiscoverIntent.FindProfiles -> findProfiles(intent)
            is DiscoverIntent.ProfilesAnswered -> profilesAnswered(intent)
            is DiscoverIntent.ChooseProfile -> chooseProfile(intent.profile)
            DiscoverIntent.DismissProfiles -> _state.update { it.copy(profiles = null) }
            is DiscoverIntent.ConsentStuck -> _state.update { it.copy(consent = intent.site) }
            is DiscoverIntent.AnswerConsent -> answerConsent(intent.accept)
            DiscoverIntent.Cancel -> cancel()
            DiscoverIntent.DismissError -> _state.update { it.copy(error = null) }
        }
    }

    private fun fail(message: String) = _state.update { it.copy(download = null, loadingProfiles = false, error = message) }

    private fun download(request: ModelDownload) {
        if (_state.value.download != null) return
        val label = ModelFiles.nameFromDisposition(request.disposition) ?: ModelFiles.nameFromUrl(request.url) ?: "model"
        _state.update { it.copy(download = DownloadProgress(label), loadingProfiles = false, error = null) }
        job = viewModelScope.launch {
            downloader.download(request) { done, total ->
                val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                _state.update { state -> state.download?.let { state.copy(download = it.copy(fraction = fraction)) } ?: state }
            }.fold(
                { downloaded(it) },
                { e ->
                    if (e is DownloadBlocked) {
                        // The page has passed the site's check: let it fetch the file.
                        _events.send(DiscoverEvent.FetchInPage(request.url, label))
                    } else if (e !is CancellationException) {
                        fail(e.message ?: "The download failed")
                    }
                },
            )
        }
    }

    private fun store(name: String, bytes: ByteArray) {
        _state.update { it.copy(download = it.download ?: DownloadProgress(name)) }
        job = viewModelScope.launch {
            downloader.store(name, bytes).fold({ downloaded(it) }, { e -> fail(e.message ?: "The download failed") })
        }
    }

    /** Into the tray, ticked; shown when it holds more than this one download. */
    private fun downloaded(models: DownloadedModels) {
        _state.update { state ->
            val known = state.tray.map { it.path }.toSet()
            val added = models.files.filterNot { it in known }.map { TrayModel(it, File(it).name.replaceFirst(STAMP, "")) }
            val tray = state.tray + added
            state.copy(download = null, tray = tray, trayShown = state.trayShown || models.files.size > 1)
        }
    }

    private fun openOnPlate() {
        val paths = _state.value.selected.map { it.path }
        if (paths.isEmpty()) return
        _state.update { it.copy(tray = emptyList(), trayShown = false) }
        viewModelScope.launch { _events.send(DiscoverEvent.OpenModels(paths)) }
    }

    private fun findProfiles(intent: DiscoverIntent.FindProfiles) {
        if (_state.value.loadingProfiles) return
        _state.update { it.copy(loadingProfiles = true, error = null) }
        viewModelScope.launch { _events.send(DiscoverEvent.AskPage(intent.origin, MakerWorld.designUrl(intent.origin, intent.model))) }
    }

    private fun profilesAnswered(intent: DiscoverIntent.ProfilesAnswered) {
        val answer = intent.answer.getOrElse { e ->
            fail("MakerWorld didn't list the print profiles (${e.message}). Are you signed in?")
            return
        }
        val profiles = MakerWorld.profiles(answer)
        if (profiles.isEmpty()) {
            fail(MakerWorld.error(answer)?.let { "MakerWorld: $it" } ?: "This model has no print profiles (3MF) to download.")
            return
        }
        _state.update { it.copy(loadingProfiles = false, profiles = ProfileChoice(intent.origin, profiles)) }
    }

    private fun chooseProfile(profile: PrintProfile) {
        val choice = _state.value.profiles ?: return
        _state.update { it.copy(profiles = null, loadingProfiles = true, error = null) }
        viewModelScope.launch {
            _events.send(DiscoverEvent.FetchProfileFile(MakerWorld.profileFileUrl(choice.origin, profile.id), profile.title))
        }
    }

    private fun answerConsent(accept: Boolean) {
        val site = _state.value.consent ?: return
        _state.update { it.copy(consent = null) }
        viewModelScope.launch { _events.send(DiscoverEvent.AnswerConsent(site, accept)) }
    }

    private fun cancel() {
        job?.cancel()
        job = null
        _state.update { it.copy(download = null) }
    }

    private companion object {
        /** The time the app puts before a download's name in storage. */
        val STAMP = Regex("""^\d{10,}_""")
    }
}
