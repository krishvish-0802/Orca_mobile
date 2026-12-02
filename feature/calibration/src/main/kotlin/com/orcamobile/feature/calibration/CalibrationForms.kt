package com.orcamobile.feature.calibration

import androidx.annotation.StringRes
import com.orcamobile.core.model.CalibrationPrinter
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationTest
import java.util.Locale

/** The entries of the desktop's Calibration menu, in its order. */
enum class CalibrationKind(@StringRes val title: Int, @StringRes val description: Int) {
    TEMPERATURE(R.string.calibration_temperature, R.string.calibration_temperature_description),
    MAX_FLOWRATE(R.string.calibration_max_flowrate, R.string.calibration_max_flowrate_description),
    PRESSURE_ADVANCE(R.string.calibration_pressure_advance, R.string.calibration_pressure_advance_description),
    FLOW_RATIO(R.string.calibration_flow_ratio, R.string.calibration_flow_ratio_description),
    RETRACTION(R.string.calibration_retraction, R.string.calibration_retraction_description),
    CORNERING(R.string.calibration_cornering, R.string.calibration_cornering_description),
    INPUT_SHAPING_FREQUENCY(R.string.calibration_shaping_frequency, R.string.calibration_shaping_frequency_description),
    INPUT_SHAPING_DAMPING(R.string.calibration_shaping_damping, R.string.calibration_shaping_damping_description),
    VFA(R.string.calibration_vfa, R.string.calibration_vfa_description),
}

/** A form's values that don't make a test, and why (the desktop dialog's message). */
data class FormProblem(@StringRes val message: Int, val args: List<Any> = emptyList())

/**
 * One calibration dialog of the desktop (src/slic3r/GUI/calib_dlg.cpp): its
 * values, starting from the dialog's defaults for the printer, the dialog's
 * check of them, and the test they make.
 */
sealed interface CalibrationForm {
    val kind: CalibrationKind

    /** 0-based filament the test prints with (the dialogs' filament picker). */
    val filament: Int

    fun withFilament(filament: Int): CalibrationForm

    /** What's wrong with the values, as the desktop's dialog says it; null when they make a test. */
    fun problem(printer: CalibrationPrinter): FormProblem?

    fun request(printer: CalibrationPrinter): CalibrationRequest

    companion object {
        fun defaults(kind: CalibrationKind, printer: CalibrationPrinter, filament: Int = 0): CalibrationForm = when (kind) {
            CalibrationKind.TEMPERATURE -> TemperatureForm(printer.temperatureStart.toDouble(), printer.temperatureEnd.toDouble(), filament = filament)
            CalibrationKind.MAX_FLOWRATE -> MaxFlowrateForm(filament = filament)
            CalibrationKind.PRESSURE_ADVANCE -> PressureAdvanceForm.of(PaMethod.TOWER, bowden = false, filament = filament)
            CalibrationKind.FLOW_RATIO -> FlowRatioForm(filament = filament)
            CalibrationKind.RETRACTION -> RetractionForm(filament = filament)
            CalibrationKind.CORNERING -> CorneringForm.of(printer, filament)
            CalibrationKind.INPUT_SHAPING_FREQUENCY -> ShapingFrequencyForm(filament = filament)
            CalibrationKind.INPUT_SHAPING_DAMPING -> ShapingDampingForm(filament = filament)
            CalibrationKind.VFA -> VfaForm(filament = filament)
        }
    }
}

/** Temp_Calibration_Dlg: the tower prints 5 °C blocks from [start] down to [end]. */
data class TemperatureForm(
    val start: Double = 230.0,
    val end: Double = 190.0,
    val resize: Boolean = true,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.TEMPERATURE
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter) =
        if (start > 500 || end < 155 || end > start - 5) FormProblem(R.string.calibration_problem_temperature) else null

    override fun request(printer: CalibrationPrinter) = CalibrationRequest(
        CalibrationTest.TEMPERATURE_TOWER, start = start, end = end, step = 5.0, nozzleBasedResize = resize, filament = filament,
    )
}

/** MaxVolumetricSpeed_Test_Dlg, in mm³/s. */
data class MaxFlowrateForm(
    val start: Double = 5.0,
    val end: Double = 20.0,
    val step: Double = 0.5,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.MAX_FLOWRATE
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter) =
        if (start <= 0 || step <= 0 || end < start + step) FormProblem(R.string.calibration_problem_range_positive) else null

    override fun request(printer: CalibrationPrinter) =
        CalibrationRequest(CalibrationTest.MAX_VOLUMETRIC_SPEED, start = start, end = end, step = step, filament = filament)
}

enum class PaMethod(val test: CalibrationTest, @StringRes val label: Int) {
    TOWER(CalibrationTest.PA_TOWER, R.string.calibration_pa_tower),
    LINE(CalibrationTest.PA_LINE, R.string.calibration_pa_line),
    PATTERN(CalibrationTest.PA_PATTERN, R.string.calibration_pa_pattern),
}

/** PA_Calibration_Dlg: the method and extruder type pick the range (reset_params). */
data class PressureAdvanceForm(
    val method: PaMethod,
    val bowden: Boolean,
    val start: Double,
    val end: Double,
    val step: Double,
    val printNumbers: Boolean,
    /** Pattern only: comma-separated, each a test (empty for the profile's). */
    val accelerations: String = "",
    val speeds: String = "",
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.PRESSURE_ADVANCE
    override fun withFilament(filament: Int) = copy(filament = filament)

    /** Another method or extruder type: the dialog's range for it. */
    fun with(method: PaMethod = this.method, bowden: Boolean = this.bowden) =
        of(method, bowden, filament).copy(accelerations = accelerations, speeds = speeds)

    /** Print numbers is the line method's choice; the others print as the dialog fixes it. */
    val numbersChoosable get() = method == PaMethod.LINE

    override fun problem(printer: CalibrationPrinter): FormProblem? {
        if (start < 0 || step < 0.001 || end < start + step) return FormProblem(R.string.calibration_problem_pa)
        if (method != PaMethod.PATTERN) return null
        val accels = parseValues(accelerations)
        val spds = parseValues(speeds)
        if (accels.isNotEmpty() && spds.isNotEmpty() && accels.min() <= spds.max()) return FormProblem(R.string.calibration_problem_pa_swapped)
        return null
    }

    override fun request(printer: CalibrationPrinter) = CalibrationRequest(
        method.test, start = start, end = end, step = step, printNumbers = printNumbers,
        speeds = if (method == PaMethod.PATTERN) parseValues(speeds) else emptyList(),
        accelerations = if (method == PaMethod.PATTERN) parseValues(accelerations) else emptyList(),
        filament = filament,
    )

    companion object {
        fun of(method: PaMethod, bowden: Boolean, filament: Int = 0): PressureAdvanceForm {
            val end = if (bowden) 1.0 else if (method == PaMethod.PATTERN) 0.08 else 0.1
            val step = when {
                bowden && method == PaMethod.PATTERN -> 0.05
                bowden -> 0.02
                method == PaMethod.PATTERN -> 0.005
                else -> 0.002
            }
            return PressureAdvanceForm(method, bowden, 0.0, end, step, printNumbers = method != PaMethod.TOWER, filament = filament)
        }

        /** ParseStringValues: whole numbers above 0, separated by commas or spaces, up to the first that isn't one. */
        fun parseValues(text: String): List<Double> =
            text.replace(',', ' ').split(' ').asSequence().filter { it.isNotBlank() }
                .map { it.toIntOrNull() }.takeWhile { it != null }.filterNotNull()
                .filter { it > 0 }.map { it.toDouble() }.toList()
    }
}

enum class FlowType(@StringRes val label: Int) {
    PASS_1(R.string.calibration_flow_pass1),
    PASS_2(R.string.calibration_flow_pass2),
    YOLO(R.string.calibration_flow_yolo),
    YOLO_PERFECTIONIST(R.string.calibration_flow_yolo_perfectionist),
}

enum class TopPattern(val wire: String, @StringRes val label: Int) {
    ARCHIMEDEAN_CHORDS("archimedeanchords", R.string.calibration_pattern_archimedean),
    MONOTONIC("monotonic", R.string.calibration_pattern_monotonic),
}

/** FlowRateCalibrationDialog: YOLO (recommended) on Archimedean chords by default. */
data class FlowRatioForm(
    val type: FlowType = FlowType.YOLO,
    val pattern: TopPattern = TopPattern.ARCHIMEDEAN_CHORDS,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.FLOW_RATIO
    override fun withFilament(filament: Int) = copy(filament = filament)
    override fun problem(printer: CalibrationPrinter): FormProblem? = null

    override fun request(printer: CalibrationPrinter) = CalibrationRequest(
        CalibrationTest.FLOW_RATE,
        pass = if (type == FlowType.PASS_1 || type == FlowType.YOLO) 1 else 2,
        linear = type == FlowType.YOLO || type == FlowType.YOLO_PERFECTIONIST,
        topPattern = pattern.wire,
        filament = filament,
    )
}

/** Retraction_Test_Dlg, in mm. */
data class RetractionForm(
    val start: Double = 0.0,
    val end: Double = 2.0,
    val step: Double = 0.1,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.RETRACTION
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter) =
        if (start < 0 || step <= 0 || end < start + step) FormProblem(R.string.calibration_problem_range_positive) else null

    override fun request(printer: CalibrationPrinter) =
        CalibrationRequest(CalibrationTest.RETRACTION, start = start, end = end, step = step, filament = filament)
}

/** The towers the input shaping and cornering tests print. */
enum class TowerModel(@StringRes val label: Int) {
    RINGING_TOWER(R.string.calibration_model_ringing),
    FAST_TOWER(R.string.calibration_model_fast),
    SCV_V2(R.string.calibration_model_scv),
}

/** Cornering_Test_Dlg: junction deviation (mm) on Marlin with it set, else jerk (mm/s). */
data class CorneringForm(
    val model: TowerModel = TowerModel.RINGING_TOWER,
    val start: Double,
    val end: Double,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.CORNERING
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter): FormProblem? {
        val max = if (printer.junctionDeviation) 0.3 else 100.0
        return if (start < 0 || end > max || start >= end) FormProblem(R.string.calibration_problem_cornering, listOf(String.format(Locale.ROOT, "%.3f", max))) else null
    }

    /** The dialog's note for values that may shift layers. */
    fun highValues(printer: CalibrationPrinter): Double? {
        val threshold = if (printer.junctionDeviation) 0.25 else 20.0
        return threshold.takeIf { end > it }
    }

    override fun request(printer: CalibrationPrinter) =
        CalibrationRequest(CalibrationTest.CORNERING, start = start, end = end, testModel = model.ordinal, filament = filament)

    companion object {
        fun of(printer: CalibrationPrinter, filament: Int = 0) =
            if (printer.junctionDeviation) CorneringForm(start = 0.0, end = 0.25, filament = filament) else CorneringForm(start = 1.0, end = 15.0, filament = filament)
    }
}

/** Input_Shaping_Freq_Test_Dlg: a frequency range per axis (one on RepRapFirmware), at one damping. */
data class ShapingFrequencyForm(
    val model: TowerModel = TowerModel.RINGING_TOWER,
    /** One of [CalibrationPrinter.shaperTypes]; null for the first. */
    val shaperType: String? = null,
    val startX: Double = 15.0,
    val endX: Double = 110.0,
    val startY: Double = 15.0,
    val endY: Double = 110.0,
    val damping: Double = 0.15,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.INPUT_SHAPING_FREQUENCY
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter): FormProblem? {
        val y = !printer.oneFrequencyRange
        if (startX < 0 || endX > 500 || startX >= endX || (y && (startY < 0 || endY > 500 || startY >= endY))) {
            return FormProblem(R.string.calibration_problem_frequency_range)
        }
        if (damping < 0 || damping >= 1) return FormProblem(R.string.calibration_problem_damping)
        return null
    }

    override fun request(printer: CalibrationPrinter): CalibrationRequest {
        val one = printer.oneFrequencyRange
        return CalibrationRequest(
            CalibrationTest.INPUT_SHAPING_FREQUENCY,
            start = damping,
            freqStartX = startX, freqEndX = endX,
            freqStartY = if (one) startX else startY, freqEndY = if (one) endX else endY,
            testModel = if (model == TowerModel.RINGING_TOWER) 0 else 1,
            shaperType = shaper(printer, shaperType),
            filament = filament,
        )
    }
}

/** Input_Shaping_Damp_Test_Dlg: one frequency per axis, a damping range. */
data class ShapingDampingForm(
    val model: TowerModel = TowerModel.RINGING_TOWER,
    val shaperType: String? = null,
    val frequencyX: Double = 30.0,
    val frequencyY: Double = 30.0,
    val start: Double = 0.0,
    val end: Double = 0.4,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.INPUT_SHAPING_DAMPING
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter): FormProblem? {
        val y = !printer.oneFrequencyRange
        if (frequencyX < 0 || frequencyX > 500 || (y && (frequencyY < 0 || frequencyY > 500))) return FormProblem(R.string.calibration_problem_frequency)
        if (start < 0 || end > 1 || start >= end) return FormProblem(R.string.calibration_problem_damping_range)
        return null
    }

    override fun request(printer: CalibrationPrinter) = CalibrationRequest(
        CalibrationTest.INPUT_SHAPING_DAMPING,
        start = start, end = end,
        freqStartX = frequencyX, freqStartY = if (printer.oneFrequencyRange) frequencyX else frequencyY,
        testModel = if (model == TowerModel.RINGING_TOWER) 0 else 1,
        shaperType = shaper(printer, shaperType),
        filament = filament,
    )
}

/** VFA_Test_Dlg, in mm/s of outer wall speed. */
data class VfaForm(
    val start: Double = 40.0,
    val end: Double = 200.0,
    val step: Double = 10.0,
    val resize: Boolean = true,
    /** Reach an end speed beyond the filament's max volumetric speed (needs [resize]). */
    val autoAdjust: Boolean = true,
    override val filament: Int = 0,
) : CalibrationForm {
    override val kind get() = CalibrationKind.VFA
    override fun withFilament(filament: Int) = copy(filament = filament)

    override fun problem(printer: CalibrationPrinter) =
        if (start <= 10 || step <= 0 || end < start + step) FormProblem(R.string.calibration_problem_vfa) else null

    override fun request(printer: CalibrationPrinter) =
        CalibrationRequest(
            CalibrationTest.VFA, start = start, end = end, step = step, nozzleBasedResize = resize, autoAdjust = autoAdjust, filament = filament,
        )
}

/** The shaper chosen, or the printer's first (as the dialogs select it). */
private fun shaper(printer: CalibrationPrinter, chosen: String?): String =
    chosen?.takeIf { it in printer.shaperTypes } ?: printer.shaperTypes.firstOrNull().orEmpty()
