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
import javax.inject.Inject

/**
 * MakerWorld and Printables inside the app: what their pages download, or send
 * through an "Open in …" button, is fetched with the browser's session and
 * opened on the plate, as desktop OrcaSlicer's Downloader does.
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
            DiscoverIntent.UnreadableLink -> _state.update { it.copy(error = "This link doesn't name a model file to open.") }
            is DiscoverIntent.PageFetched -> store(intent.name, intent.bytes)
            is DiscoverIntent.PageFetchFailed -> _state.update { it.copy(download = null, error = intent.message) }
            is DiscoverIntent.Choose -> choose(intent.path)
            DiscoverIntent.DismissChoice -> _state.update { it.copy(choice = null) }
            DiscoverIntent.Cancel -> cancel()
            DiscoverIntent.DismissError -> _state.update { it.copy(error = null) }
        }
    }

    private fun download(request: ModelDownload) {
        if (_state.value.download != null) return
        val label = ModelFiles.nameFromDisposition(request.disposition) ?: ModelFiles.nameFromUrl(request.url) ?: "model"
        _state.update { it.copy(download = DownloadProgress(label), error = null, choice = null) }
        job = viewModelScope.launch {
            downloader.download(request) { done, total ->
                val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                _state.update { state -> state.download?.let { state.copy(download = it.copy(fraction = fraction)) } ?: state }
            }.fold(
                { opened(it) },
                { e ->
                    if (e is DownloadBlocked) {
                        // The page has passed the site's check: let it fetch the file.
                        _events.send(DiscoverEvent.FetchInPage(request.url, label))
                    } else if (e !is CancellationException) {
                        _state.update { it.copy(download = null, error = e.message ?: "The download failed") }
                    }
                },
            )
        }
    }

    private fun store(name: String, bytes: ByteArray) {
        _state.update { it.copy(download = it.download ?: DownloadProgress(name)) }
        job = viewModelScope.launch {
            downloader.store(name, bytes).fold(
                { opened(it) },
                { e -> _state.update { it.copy(download = null, error = e.message ?: "The download failed") } },
            )
        }
    }

    private suspend fun opened(models: DownloadedModels) {
        if (models.files.size == 1) {
            _state.update { it.copy(download = null) }
            _events.send(DiscoverEvent.OpenModel(models.files.single()))
        } else {
            _state.update { it.copy(download = null, choice = models) }
        }
    }

    private fun choose(path: String) {
        _state.update { it.copy(choice = null) }
        viewModelScope.launch { _events.send(DiscoverEvent.OpenModel(path)) }
    }

    private fun cancel() {
        job?.cancel()
        job = null
        _state.update { it.copy(download = null) }
    }
}
