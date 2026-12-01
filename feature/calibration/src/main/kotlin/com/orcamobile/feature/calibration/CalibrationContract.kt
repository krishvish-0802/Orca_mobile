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
)

sealed interface CalibrationIntent {
    data class Open(val kind: CalibrationKind) : CalibrationIntent

    /** The open form with new values. */
    data class Update(val form: CalibrationForm) : CalibrationIntent

    data object Close : CalibrationIntent

    /** Builds the test and opens it on the plate. */
    data object Start : CalibrationIntent

    data object Retry : CalibrationIntent
}

sealed interface CalibrationEvent {
    /** The test is built: open the plate at [path]; [notes] are the defaults the engine chose. */
    data class OpenPlate(val path: String, val notes: List<String>) : CalibrationEvent
}
