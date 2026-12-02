package com.orcamobile.feature.calibration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orcamobile.core.domain.calibration.CalibrationRuns
import com.orcamobile.core.domain.calibration.FinishCalibrationUseCase
import com.orcamobile.core.domain.calibration.StartCalibrationUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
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
 * The desktop's Calibration menu: each test's dialog, filled with its defaults
 * for the chosen printer and filament, and checked as the dialog checks it; a
 * test started opens on the plate with the settings it needs as unsaved changes.
 */
@HiltViewModel
class CalibrationViewModel @Inject constructor(
    private val startCalibration: StartCalibrationUseCase,
    private val finishCalibration: FinishCalibrationUseCase,
    private val runs: CalibrationRuns,
) : ViewModel() {

    private val _state = MutableStateFlow(CalibrationUiState())
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    private val _events = Channel<CalibrationEvent>(Channel.BUFFERED)
    val events: Flow<CalibrationEvent> = _events.receiveAsFlow()

    init {
        load()
        viewModelScope.launch {
            runs.current.collect { run ->
                _state.update { it.copy(running = run?.let { r -> RunningTest(r.name, ResultForm.kindOf(r.request.test)) }) }
            }
        }
    }

    fun onIntent(intent: CalibrationIntent) {
        when (intent) {
            is CalibrationIntent.Open -> open(intent.kind)
            is CalibrationIntent.Update -> update(intent.form)
            CalibrationIntent.Close -> _state.update { it.copy(form = null, problem = null, error = null) }
            CalibrationIntent.Start -> start()
            CalibrationIntent.Retry -> load()
            is CalibrationIntent.OpenResult -> openResult(intent.kind)
            is CalibrationIntent.UpdateResult -> updateResult(intent.form)
            CalibrationIntent.CloseResult -> _state.update { it.copy(result = null, error = null) }
            CalibrationIntent.SaveResult -> saveResult()
            CalibrationIntent.PutBack -> putBack()
        }
    }

    private fun load(filament: Int = 0) {
        _state.update { it.copy(loading = true, unavailable = null) }
        viewModelScope.launch {
            val selection = startCalibration.selection().getOrElse { e ->
                _state.update { it.copy(loading = false, unavailable = e.message) }
                return@launch
            }
            startCalibration.printer(filament).fold(
                { printer ->
                    _state.update {
                        it.copy(loading = false, printer = printer, printerName = selection.printer, filaments = selection.filaments)
                    }
                },
                { e -> _state.update { it.copy(loading = false, unavailable = e.message ?: e.javaClass.simpleName) } },
            )
        }
    }

    private fun open(kind: CalibrationKind) {
        val printer = _state.value.printer ?: return
        _state.update { it.copy(form = CalibrationForm.defaults(kind, printer), problem = null, error = null) }
    }

    private fun update(form: CalibrationForm) {
        val previous = _state.value.form
        _state.update { it.copy(form = form, problem = null, error = null) }
        // Another filament: the temperature tower starts from its recommended range (as the desktop's dialog).
        if (previous != null && previous.filament != form.filament) {
            viewModelScope.launch {
                val printer = startCalibration.printer(form.filament).getOrNull() ?: return@launch
                _state.update { state ->
                    val current = state.form
                    val refreshed = if (current is TemperatureForm && current.filament == form.filament) {
                        current.copy(start = printer.temperatureStart.toDouble(), end = printer.temperatureEnd.toDouble())
                    } else {
                        current
                    }
                    state.copy(printer = printer, form = refreshed)
                }
            }
        }
    }

    private fun openResult(kind: CalibrationKind?) {
        val printer = _state.value.printer ?: return
        val run = runs.current.value
        val form = when {
            kind == null -> run?.let { ResultForm.of(it.request) }
            run != null && ResultForm.kindOf(run.request.test) == kind -> ResultForm.of(run.request)
            else -> ResultForm.defaults(kind, printer, _state.value.form?.filament ?: 0)
        } ?: return
        _state.update { it.copy(form = null, problem = null, result = form, current = emptyMap(), error = null) }
        readCurrent(form)
    }

    private fun updateResult(form: ResultForm) {
        val previous = _state.value.result
        _state.update { it.copy(result = form, error = null) }
        if (previous?.filament != form.filament) readCurrent(form)
    }

    /** The values the result is worked out from, without the test's settings. */
    private fun readCurrent(form: ResultForm) {
        if (form.reads.isEmpty()) return
        viewModelScope.launch {
            finishCalibration.values(form.filament, form.reads).fold(
                { values -> _state.update { if (it.result?.filament == form.filament) it.copy(current = values) else it } },
                { e -> _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) } },
            )
        }
    }

    private fun saveResult() {
        val state = _state.value
        val form = state.result ?: return
        val printer = state.printer ?: return
        if (state.saving) return
        val values = form.values(state.current, printer) ?: return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            finishCalibration.save(values, form.filament).fold(
                {
                    _state.update { it.copy(saving = false, result = null) }
                    _events.send(CalibrationEvent.ResultKept)
                },
                { e -> _state.update { it.copy(saving = false, error = e.message ?: e.javaClass.simpleName) } },
            )
        }
    }

    private fun putBack() {
        viewModelScope.launch {
            finishCalibration.restore().fold(
                { _events.send(CalibrationEvent.SettingsPutBack) },
                { e -> _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) } },
            )
        }
    }

    private fun start() {
        val state = _state.value
        val form = state.form ?: return
        val printer = state.printer ?: return
        if (state.starting) return
        form.problem(printer)?.let { problem ->
            _state.update { it.copy(problem = problem) }
            return
        }
        _state.update { it.copy(starting = true, error = null) }
        viewModelScope.launch {
            startCalibration(form.request(printer)).fold(
                { started ->
                    _state.update { it.copy(starting = false, form = null) }
                    _events.send(CalibrationEvent.OpenPlate(started.path, started.notes))
                },
                { e -> _state.update { it.copy(starting = false, error = e.message ?: e.javaClass.simpleName) } },
            )
        }
    }
}
