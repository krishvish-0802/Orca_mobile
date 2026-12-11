package com.orcamobile.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orcamobile.core.domain.engine.PresetCatalog
import com.orcamobile.core.domain.model.ModelImportRepository
import com.orcamobile.core.domain.model.SampleModelRepository
import com.orcamobile.core.domain.model.UserSettingsRepository
import com.orcamobile.core.domain.presets.PresetChange
import com.orcamobile.core.domain.presets.PresetPicker
import com.orcamobile.core.domain.presets.PresetSwitcher
import com.orcamobile.core.domain.presets.UnsavedChoice
import com.orcamobile.core.domain.printer.WatchChosenPrinterUseCase
import com.orcamobile.core.domain.project.ProjectRepository
import com.orcamobile.core.domain.update.AppUpdates
import com.orcamobile.core.domain.usecase.GetEngineStatusUseCase
import com.orcamobile.core.model.AppUpdate
import com.orcamobile.core.model.EngineStatus
import com.orcamobile.core.model.InstallStart
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val getEngineStatus: GetEngineStatusUseCase,
    private val presets: PresetPicker,
    private val imports: ModelImportRepository,
    private val samples: SampleModelRepository,
    private val updates: AppUpdates,
    private val switcher: PresetSwitcher,
    private val settings: UserSettingsRepository,
    private val watchPrinter: WatchChosenPrinterUseCase,
    private val catalog: PresetCatalog,
    private val projects: ProjectRepository,
) : ViewModel() {

    private var showcaseRound = 0
    private var showcaseJob: Job? = null

    private var lastCheck = 0L
    private var dismissedVersion = 0L
    private var downloadJob: Job? = null

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _events = Channel<HomeEvent>(Channel.BUFFERED)
    val events: Flow<HomeEvent> = _events.receiveAsFlow()

    init {
        val engine = getEngineStatus().toUiState()
        _state.update { it.copy(engine = engine) }
        if (engine is EngineUiState.Ready) {
            viewModelScope.launch {
                if (!settings.setupDone()) _events.send(HomeEvent.OpenSetup)
                presets.load()
            }
            viewModelScope.launch {
                presets.choices.collect { choices ->
                    _state.update { it.copy(printerSetup = choices) }
                    // The chosen printer's bed, for the plate behind the screen.
                    val chosen = choices.selection
                    val bed = chosen?.let { catalog.bedShape(it.vendor, it.printer).getOrNull() }
                    if (bed != null && bed != _state.value.bed) _state.update { it.copy(bed = bed) }
                }
            }
            viewModelScope.launch { settings.darkBuildArea.collect { dark -> _state.update { it.copy(darkBuildArea = dark) } } }
            viewModelScope.launch { watchPrinter().collect { printer -> _state.update { it.copy(printer = printer) } } }
        }
    }

    /**
     * Makes the next showcase round: the next model (a vase, a toy car, a
     * gear, …) alone in the plate's middle, in the next colour; the previous
     * round's project is let go once the new one shows.
     */
    private fun nextShowcase() {
        val bed = _state.value.bed ?: return
        if (_state.value.engine !is EngineUiState.Ready || showcaseJob?.isActive == true) return
        showcaseJob = viewModelScope.launch {
            val models = runCatching { samples.showcasePaths() }.getOrDefault(emptyList())
            if (models.isEmpty()) return@launch
            val round = showcaseRound++
            val project = projects.createEmpty(SHOWCASE_NAME).getOrNull() ?: return@launch
            val (cx, cy) = bed.center
            if (projects.addFiles(project.id, listOf(models[round % models.size]), cx, cy).isFailure) {
                projects.release(project.id)
                return@launch
            }
            val previous = _state.value.showcase?.project
            val colour = SHOWCASE_COLOURS[round % SHOWCASE_COLOURS.size]
            _state.update { it.copy(showcase = ShowcaseUi(project.id, round, colour)) }
            if (previous != null) {
                // Once the plate has taken the new one up.
                delay(SHOWCASE_RELEASE_DELAY_MILLIS)
                projects.release(previous)
            }
        }
    }

    private fun stopShowcase() {
        showcaseJob?.cancel()
        val shown = _state.value.showcase ?: return
        _state.update { it.copy(showcase = null) }
        projects.release(shown.project)
    }

    override fun onCleared() {
        _state.value.showcase?.let { projects.release(it.project) }
    }

    private fun changePreset(change: PresetChange) {
        viewModelScope.launch {
            runCatching { switcher.request(change) }.onSuccess { prompt -> _state.update { it.copy(unsaved = prompt) } }
        }
    }

    /** Makes the waiting preset change with [choice]; a save that fails asks again, saying why. */
    private fun resolveUnsaved(choice: UnsavedChoice?) {
        val prompt = _state.value.unsaved ?: return
        _state.update { it.copy(unsaved = null) }
        if (choice == null) return
        viewModelScope.launch {
            switcher.switch(prompt.change, choice).onFailure { error ->
                _state.update { it.copy(unsaved = prompt.copy(error = error.message ?: error.javaClass.simpleName)) }
            }
        }
    }

    fun onIntent(intent: HomeIntent) {
        when (intent) {
            is HomeIntent.SelectVendor -> viewModelScope.launch { presets.selectVendor(intent.vendor) }
            HomeIntent.NextShowcase -> nextShowcase()
            HomeIntent.StopShowcase -> stopShowcase()
            is HomeIntent.SelectPrinter -> changePreset(PresetChange.Printer(intent.printer))
            is HomeIntent.SelectProcess -> changePreset(PresetChange.Process(intent.process))
            is HomeIntent.SelectFilament -> changePreset(PresetChange.Filament(0, intent.filament))
            is HomeIntent.ResolveUnsaved -> resolveUnsaved(intent.choice)
            is HomeIntent.ImportModel -> importModel(intent.uri)
            HomeIntent.OpenSample -> viewModelScope.launch { _events.send(HomeEvent.OpenModel(samples.calibrationCubePath())) }
            HomeIntent.CheckForUpdate -> checkForUpdate()
            HomeIntent.DownloadUpdate -> downloadUpdate()
            HomeIntent.InstallUpdate -> installUpdate()
            HomeIntent.DismissUpdate -> {
                (_state.value.update.update())?.let { dismissedVersion = it.versionCode }
                _state.update { it.copy(update = UpdateUiState.None) }
            }
        }
    }

    // --- updates ------------------------------------------------------------

    /**
     * At most once a minute. A found update stays until it is installed or
     * dismissed, unless a newer build turns up meanwhile: that replaces it
     * (not while one is downloading).
     */
    private fun checkForUpdate() {
        val now = System.currentTimeMillis()
        if (now - lastCheck < CHECK_INTERVAL_MS || _state.value.update is UpdateUiState.Downloading) return
        lastCheck = now
        viewModelScope.launch {
            // Offline or GitHub unreachable: nothing to show, try again later.
            val update = updates.check().getOrNull() ?: return@launch
            if (update.versionCode <= dismissedVersion) return@launch
            _state.update { state ->
                val shown = state.update
                val newer = shown.update()?.let { update.versionCode > it.versionCode } ?: true
                if (newer && shown !is UpdateUiState.Downloading) state.copy(update = UpdateUiState.Available(update)) else state
            }
        }
    }

    private fun downloadUpdate() {
        val update = _state.value.update.update() ?: return
        if (downloadJob?.isActive == true) return
        _state.update { it.copy(update = UpdateUiState.Downloading(update, null)) }
        downloadJob = viewModelScope.launch {
            updates.download(update) { read, total ->
                val percent = if (total > 0) (read * 100 / total).toInt() else null
                _state.update { state ->
                    val current = state.update
                    if (current is UpdateUiState.Downloading && current.percent != percent) {
                        state.copy(update = current.copy(percent = percent))
                    } else {
                        state
                    }
                }
            }.fold(
                { path ->
                    _state.update { it.copy(update = UpdateUiState.Ready(update, path)) }
                    installUpdate()
                },
                { error -> _state.update { it.copy(update = UpdateUiState.Failed(update, error.message ?: "Download failed")) } },
            )
        }
    }

    private fun installUpdate() {
        val ready = _state.value.update as? UpdateUiState.Ready ?: return
        updates.install(ready.apkPath).fold(
            { start -> _state.update { it.copy(update = ready.copy(needsPermission = start == InstallStart.NeedsPermission)) } },
            { error -> _state.update { it.copy(update = UpdateUiState.Failed(ready.update, error.message ?: "Install failed")) } },
        )
    }

    private fun UpdateUiState.update(): AppUpdate? = when (this) {
        UpdateUiState.None -> null
        is UpdateUiState.Available -> update
        is UpdateUiState.Downloading -> update
        is UpdateUiState.Ready -> update
        is UpdateUiState.Failed -> update
    }

    // --- opening models -----------------------------------------------------

    private fun importModel(uri: String) {
        if (_state.value.importing) return
        _state.update { it.copy(importing = true, importError = null) }
        viewModelScope.launch {
            imports.import(uri).fold(
                { path ->
                    _state.update { it.copy(importing = false) }
                    _events.send(HomeEvent.OpenModel(path))
                },
                { error -> _state.update { it.copy(importing = false, importError = error.message ?: "Import failed") } },
            )
        }
    }

    private companion object {
        const val CHECK_INTERVAL_MS = 60 * 1000L
    }

    private fun EngineStatus.toUiState(): EngineUiState = when (this) {
        is EngineStatus.Available -> EngineUiState.Ready(info)
        is EngineStatus.Unavailable -> EngineUiState.Unavailable(reason)
    }
}

/** The showcase: its projects' name, its filament colours in turn (ARGB), and when an old round goes. */
private const val SHOWCASE_NAME = "Showcase"
private val SHOWCASE_COLOURS = listOf(
    0xFF00AE42, // Orca green
    0xFFE5484D, // red
    0xFF3B82F6, // blue
    0xFFF5B301, // amber
    0xFF8B5CF6, // violet
    0xFFF97316, // orange
    0xFF14B8A6, // teal
    0xFFE8E4DA, // ivory
)
private const val SHOWCASE_RELEASE_DELAY_MILLIS = 1500L
