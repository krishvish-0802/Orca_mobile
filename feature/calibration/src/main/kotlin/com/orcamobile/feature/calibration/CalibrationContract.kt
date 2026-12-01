package com.orcamobile.feature.calibration

import com.orcamobile.core.model.CalibrationPrinter

/** Everything the calibration screen renders. Produced only by [CalibrationViewModel]. */
data class CalibrationUiState(
    val loading: Boolean = true,
    /** The chosen printer and filaments, as the tests will print with them. */
    val printerName: String? = null,
    val filaments: List<String> = emptyList(),
    /** What the forms offer for the printer; null until known. */
    val printer: CalibrationPrinter? = null,
    /** Why there are no tests to start (no printer chosen, the engine missing). */
    val unavailable: String? = null,
    /** The dialog open, with its values. */
    val form: CalibrationForm? = null,
    /** What's wrong with the form's values, after trying to start. */
    val problem: FormProblem? = null,
    val starting: Boolean = false,
    val error: String? = null,
    /** The test started and not finished: its settings are still unsaved changes. */
    val running: RunningTest? = null,
    /** The result being entered, with the current values it's worked out from. */
    val result: ResultForm? = null,
    val current: Map<String, String> = emptyMap(),
    val saving: Boolean = false,
)

/** A test in progress, as the screen names it. */
data class RunningTest(val name: String, val kind: CalibrationKind)

sealed interface CalibrationIntent {
    data class Open(val kind: CalibrationKind) : CalibrationIntent

    /** The open form with new values. */
    data class Update(val form: CalibrationForm) : CalibrationIntent

    data object Close : CalibrationIntent

    /** Builds the test and opens it on the plate. */
    data object Start : CalibrationIntent

    data object Retry : CalibrationIntent

    /** Enter the result of the running test, or of [kind] printed earlier. */
    data class OpenResult(val kind: CalibrationKind? = null) : CalibrationIntent

    data class UpdateResult(val form: ResultForm) : CalibrationIntent

    data object CloseResult : CalibrationIntent

    /** Puts the test's settings back and keeps the result as unsaved changes. */
    data object SaveResult : CalibrationIntent

    /** Puts the running test's settings back, keeping no result. */
    data object PutBack : CalibrationIntent
}

sealed interface CalibrationEvent {
    /** The test is built: open the plate at [path]; [notes] are the defaults the engine chose. */
    data class OpenPlate(val path: String, val notes: List<String>) : CalibrationEvent

    /** The result is an unsaved change: offer saving it to the preset. */
    data object ResultKept : CalibrationEvent

    data object SettingsPutBack : CalibrationEvent
}
