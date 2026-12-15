package com.orcamobile.feature.devices

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orcamobile.core.domain.printer.CameraFrames
import com.orcamobile.core.domain.printer.NetworkReach
import com.orcamobile.core.domain.printer.PrintWatcher
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.domain.printer.PrinterRepository
import com.orcamobile.core.domain.printer.PrinterSessions
import com.orcamobile.core.domain.printer.TimelapseStore
import com.orcamobile.core.domain.printer.printerHostName
import com.orcamobile.core.model.Axis
import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.PrintRecord
import com.orcamobile.core.model.PrinterFile
import com.orcamobile.core.model.PrinterReach
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.model.SavedPrinter
import com.orcamobile.core.model.TimelapseState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the printer's protocol lets the screen do. */
data class PrinterAbilities(
    val jobs: Boolean = false,
    val heaters: Set<HeaterKind> = emptySet(),
    val fans: Set<FanKind> = emptySet(),
    val speed: IntRange? = null,
    val home: Boolean = false,
    /** Moving the toolhead by a step. */
    val jog: Boolean = false,
    /** Sending G-code; [consoleOutput] whether the printer's answers come back. */
    val console: Boolean = false,
    val consoleOutput: Boolean = false,
    val light: Boolean = false,
    val camera: Boolean = false,
    val files: Boolean = false,
    val history: Boolean = false,
    /** Its prints' time-lapse videos, to save to the phone. */
    val timelapses: Boolean = false,
)

sealed interface CameraUi {
    data object Off : CameraUi

    data object Starting : CameraUi

    data class Showing(val frame: ImageBitmap?) : CameraUi

    data class Failed(val message: String) : CameraUi
}

sealed interface ListUi<out T> {
    data object NotLoaded : ListUi<Nothing>

    data object Loading : ListUi<Nothing>

    data class Loaded<T>(val items: List<T>) : ListUi<T>

    data class Failed(val message: String) : ListUi<Nothing>
}

data class PrinterUiState(
    val printer: SavedPrinter? = null,
    /** Null where the protocol only takes uploads. */
    val status: PrinterState? = null,
    val abilities: PrinterAbilities = PrinterAbilities(),
    val camera: CameraUi = CameraUi.Off,
    val files: ListUi<PrinterFile> = ListUi.NotLoaded,
    val history: ListUi<PrintRecord> = ListUi.NotLoaded,
    /** What a command the printer refused said, until dismissed. */
    val problem: String? = null,
    /** The console while open: what was sent and answered, oldest first; null when closed. */
    val console: List<String>? = null,
    /** Whether the app says when this printer's print ends. */
    val watching: Boolean = false,
    /** How the phone reaches it now: at home, remotely through a VPN, or not from here. */
    val reach: PrinterReach = PrinterReach.UNKNOWN,
    /** Time-lapse videos being saved to the phone, or saved, by print id. */
    val timelapses: Map<String, TimelapseSave> = emptyMap(),
)

/** A print's time-lapse video on its way to the phone's Movies. */
sealed interface TimelapseSave {
    /** The printer getting it ready to download, which takes it a while. */
    data object Preparing : TimelapseSave

    /** Downloading: how far, 0 to 1; null while the size isn't known. */
    data class Saving(val progress: Float?) : TimelapseSave

    /** In the phone's Movies, at [uri], to open or share. */
    data class Saved(val uri: String) : TimelapseSave

    data class Failed(val message: String) : TimelapseSave
}

sealed interface PrinterIntent {
    data object Pause : PrinterIntent
    data object Resume : PrinterIntent
    data object Stop : PrinterIntent
    data class SetTemperature(val heater: HeaterKind, val celsius: Int) : PrinterIntent
    data class SetFan(val fan: FanKind, val percent: Int) : PrinterIntent
    data class SetSpeed(val percent: Int) : PrinterIntent
    data class SetLight(val on: Boolean) : PrinterIntent
    data object Home : PrinterIntent
    data class Jog(val axis: Axis, val millimetres: Double) : PrinterIntent
    data object ToggleConsole : PrinterIntent
    data object ToggleWatch : PrinterIntent
    data class SendGcode(val gcode: String) : PrinterIntent
    data object ToggleCamera : PrinterIntent
    data object LoadFiles : PrinterIntent
    data class PrintFile(val file: PrinterFile) : PrinterIntent
    data class DeleteFile(val file: PrinterFile) : PrinterIntent
    data object LoadHistory : PrinterIntent

    /** Saves a print's time-lapse video to the phone. */
    data class SaveTimelapse(val record: PrintRecord) : PrinterIntent
    data object DismissProblem : PrinterIntent
}

/** One printer: its live status, and the controls its protocol offers. */
@HiltViewModel
class PrinterViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    repository: PrinterRepository,
    private val sessions: PrinterSessions,
    private val cameraFrames: CameraFrames,
    private val watcher: PrintWatcher,
    private val networkReach: NetworkReach,
    private val timelapseStore: TimelapseStore,
) : ViewModel() {
    private val printerId: String = checkNotNull(savedStateHandle.get<String>(DEVICES_PRINTER_ARG)) { "No printer to show" }
    private val _state = MutableStateFlow(PrinterUiState())
    val state: StateFlow<PrinterUiState> = _state.asStateFlow()

    private var connection: PrinterConnection? = null
    private var statusJob: Job? = null
    private var reachJob: Job? = null
    private var reachHost: String? = null
    private var cameraJob: Job? = null
    private var consoleJob: Job? = null

    init {
        viewModelScope.launch {
            repository.printers.map { list -> list.firstOrNull { it.id == printerId } }.filterNotNull().collect { printer -> follow(printer) }
        }
        viewModelScope.launch {
            watcher.watched.collect { watched -> _state.update { it.copy(watching = watched.any { print -> print.printer.id == printerId }) } }
        }
    }

    /** Follows [printer]'s connection (a new one when its address changed). */
    private fun follow(printer: SavedPrinter) {
        val next = sessions.connection(printer)
        _state.update { it.copy(printer = printer, abilities = abilitiesOf(next)) }
        followReach(printerHostName(printer.host.baseUrl))
        if (next === connection) return
        connection = next
        statusJob?.cancel()
        stopCamera()
        closeConsole()
        // Abilities can follow the state (a chamber heater, once seen).
        statusJob = next?.let { live -> viewModelScope.launch { live.state.collect { status -> _state.update { it.copy(status = status, abilities = abilitiesOf(live)) } } } }
        if (next == null) _state.update { it.copy(status = null) }
    }

    /** How [host] is reached, as networks come and go (again when the address changed). */
    private fun followReach(host: String?) {
        if (host == reachHost && reachJob != null) return
        reachHost = host
        reachJob?.cancel()
        reachJob = host?.let { viewModelScope.launch { networkReach.reach(it).collect { reach -> _state.update { state -> state.copy(reach = reach) } } } }
        if (host == null) _state.update { it.copy(reach = PrinterReach.UNKNOWN) }
    }

    fun onIntent(intent: PrinterIntent) {
        val live = connection ?: return
        when (intent) {
            PrinterIntent.Pause -> act { live.jobs?.pause() }
            PrinterIntent.Resume -> act { live.jobs?.resume() }
            PrinterIntent.Stop -> act { live.jobs?.stop() }
            is PrinterIntent.SetTemperature -> act { live.temperatures?.setTarget(intent.heater, intent.celsius) }
            is PrinterIntent.SetFan -> act { live.fans?.setFan(intent.fan, intent.percent) }
            is PrinterIntent.SetSpeed -> act { live.fans?.setSpeed(intent.percent) }
            is PrinterIntent.SetLight -> act { live.light?.setLight(intent.on) }
            PrinterIntent.Home -> act { live.motion?.home() }
            is PrinterIntent.Jog -> act { live.motion?.takeIf { it.canJog }?.jog(intent.axis, intent.millimetres) }
            PrinterIntent.ToggleWatch -> _state.value.printer?.let { printer ->
                if (_state.value.watching) watcher.stop(printer.id) else watcher.watch(printer)
            }
            PrinterIntent.ToggleConsole -> if (_state.value.console == null) openConsole(live) else closeConsole()
            is PrinterIntent.SendGcode -> sendGcode(live, intent.gcode)
            PrinterIntent.ToggleCamera -> if (_state.value.camera == CameraUi.Off || _state.value.camera is CameraUi.Failed) startCamera(live) else stopCamera()
            PrinterIntent.LoadFiles -> loadFiles(live)
            is PrinterIntent.PrintFile -> act { live.files?.print(intent.file) }
            is PrinterIntent.DeleteFile -> viewModelScope.launch {
                live.files?.delete(listOf(intent.file))?.onFailure { e -> showProblem(e) }
                loadFiles(live)
            }
            PrinterIntent.LoadHistory -> viewModelScope.launch {
                val history = live.history ?: return@launch
                _state.update { it.copy(history = ListUi.Loading) }
                val result = history.recent()
                _state.update { it.copy(history = result.fold({ list -> ListUi.Loaded(list) }, { e -> ListUi.Failed(message(e)) })) }
            }
            PrinterIntent.DismissProblem -> _state.update { it.copy(problem = null) }
            is PrinterIntent.SaveTimelapse -> saveTimelapse(live, intent.record)
        }
    }

    /** The printer readies the video (it can take it half a minute), then it is downloaded into Movies. */
    private fun saveTimelapse(live: PrinterConnection, record: PrintRecord) {
        val timelapse = record.timelapse?.takeIf { it.state == TimelapseState.READY } ?: return
        val videos = live.timelapses ?: return
        val now = _state.value.timelapses[record.id]
        if (now is TimelapseSave.Preparing || now is TimelapseSave.Saving) return
        fun set(save: TimelapseSave) = _state.update { it.copy(timelapses = it.timelapses + (record.id to save)) }
        set(TimelapseSave.Preparing)
        viewModelScope.launch {
            val result = videos.downloadUrl(timelapse).mapCatching { url ->
                set(TimelapseSave.Saving(null))
                timelapseStore.save(url, timelapseTitle(record)) { progress -> set(TimelapseSave.Saving(progress)) }.getOrThrow()
            }
            set(result.fold({ TimelapseSave.Saved(it) }, { TimelapseSave.Failed(message(it)) }))
        }
    }

    private fun act(command: suspend () -> Result<Unit>?) {
        viewModelScope.launch { command()?.onFailure(::showProblem) }
    }

    private fun showProblem(error: Throwable) = _state.update { it.copy(problem = message(error)) }

    private fun message(error: Throwable) = error.message ?: error.javaClass.simpleName

    private fun loadFiles(live: PrinterConnection) {
        val files = live.files ?: return
        _state.update { it.copy(files = ListUi.Loading) }
        viewModelScope.launch {
            val result = files.list()
            _state.update { it.copy(files = result.fold({ list -> ListUi.Loaded(list.sortedBy { f -> f.name.lowercase() }) }, { e -> ListUi.Failed(message(e)) })) }
        }
    }

    private fun openConsole(live: PrinterConnection) {
        val console = live.console ?: return
        _state.update { it.copy(console = emptyList()) }
        val output = console.output ?: return
        consoleJob = viewModelScope.launch {
            runCatching { output.collect { line -> addConsoleLine(line) } }
                .onFailure { e -> if (e !is CancellationException) addConsoleLine("!! ${message(e)}") }
        }
    }

    private fun closeConsole() {
        consoleJob?.cancel()
        consoleJob = null
        _state.update { it.copy(console = null) }
    }

    private fun sendGcode(live: PrinterConnection, gcode: String) {
        val console = live.console ?: return
        val text = gcode.trim().ifEmpty { return }
        // Shown as typed when the printer won't echo it back.
        if (_state.value.console != null && !_state.value.abilities.consoleOutput) addConsoleLine("> $text")
        act { console.send(text) }
    }

    private fun addConsoleLine(line: String) = _state.update { state ->
        state.console?.let { lines -> state.copy(console = (lines + line).takeLast(CONSOLE_LINES)) } ?: state
    }

    private fun startCamera(live: PrinterConnection) {
        val camera = live.camera ?: return
        _state.update { it.copy(camera = CameraUi.Starting) }
        cameraJob = viewModelScope.launch {
            val feed = camera.open().getOrElse { e ->
                _state.update { it.copy(camera = CameraUi.Failed(message(e))) }
                return@launch
            }
            _state.update { it.copy(camera = CameraUi.Showing(null)) }
            runCatching {
                cameraFrames.frames(feed)
                    .conflate()
                    .map { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                    .flowOn(Dispatchers.Default)
                    .collect { frame -> if (frame != null) _state.update { it.copy(camera = CameraUi.Showing(frame)) } }
            }.onFailure { e ->
                if (e !is CancellationException) _state.update { it.copy(camera = CameraUi.Failed(message(e))) }
            }
        }
    }

    private fun stopCamera() {
        val wasOn = cameraJob != null
        cameraJob?.cancel()
        cameraJob = null
        _state.update { it.copy(camera = CameraUi.Off) }
        val live = connection
        if (wasOn && live != null) viewModelScope.launch { withContext(NonCancellable) { live.camera?.release() } }
    }

    override fun onCleared() {
        // The connection stays open for the list and notifications; only the camera stops.
        val wasOn = cameraJob != null
        cameraJob?.cancel()
        val live = connection ?: return
        // The screen's scope is gone: a short-lived one tells the printer it can stop streaming.
        if (wasOn) CoroutineScope(Dispatchers.IO).launch { live.camera?.release() }
    }

    private fun abilitiesOf(live: PrinterConnection?) = if (live == null) {
        PrinterAbilities()
    } else {
        PrinterAbilities(
            jobs = live.jobs != null,
            heaters = live.temperatures?.heaters.orEmpty(),
            fans = live.fans?.fans.orEmpty(),
            speed = live.fans?.speedRange,
            home = live.motion != null,
            jog = live.motion?.canJog == true,
            console = live.console != null,
            consoleOutput = live.console?.output != null,
            light = live.light != null,
            camera = live.camera != null,
            files = live.files != null,
            history = live.history != null,
            timelapses = live.history != null && live.timelapses != null,
        )
    }

    /** Waits until the printer is known (for tests). */
    internal suspend fun awaitPrinter() = state.first { it.printer != null }

    private companion object {
        /** Lines the console keeps. */
        const val CONSOLE_LINES = 200
    }
}

/** A saved time-lapse's name: the print's, without its extension, and when it started. */
internal fun timelapseTitle(record: PrintRecord): String {
    val name = record.fileName.substringBeforeLast('.').ifBlank { "Print" }
    val started = record.startedEpochSeconds?.let {
        java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(java.util.Date(it * 1000))
    }
    return listOfNotNull(name, "timelapse", started).joinToString(" ")
}
