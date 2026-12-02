package com.orcamobile.core.domain.calibration

import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.PresetSelection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A calibration test started and not yet finished: what it was, and the
 * unsaved changes its settings replaced (null where there was none), so
 * finishing it puts them back.
 */
data class CalibrationRun(
    val request: CalibrationRequest,
    val name: String,
    val selection: PresetSelection,
    val replaced: Map<String, String?>,
)

/** The test in progress, for the app's run (a test's settings are unsaved changes, kept as long). */
@Singleton
class CalibrationRuns @Inject constructor() {
    private val _current = MutableStateFlow<CalibrationRun?>(null)
    val current: StateFlow<CalibrationRun?> = _current.asStateFlow()

    fun start(run: CalibrationRun) {
        // A second test on top of the first: putting back restores what was there before either.
        val earlier = _current.value?.takeIf { it.selection == run.selection }
        _current.value = if (earlier == null) run else run.copy(replaced = run.replaced + earlier.replaced)
    }

    fun finish() {
        _current.value = null
    }
}
