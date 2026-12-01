package com.orcamobile.feature.calibration

import androidx.annotation.StringRes
import com.orcamobile.core.model.CalibrationPrinter
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationTest
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.floor

/** One setting a result changes, as shown before it's kept: its label and new value. */
data class ResultLine(@StringRes val label: Int, val value: String)

/**
 * What was read off a printed test, and the settings it gives (the values the
 * desktop's guide says to enter). Tests that step through a range per mm of
 * height take the height measured, as the G-code generator stepped it.
 */
sealed interface ResultForm {
    val kind: CalibrationKind
    val filament: Int

    /** Current values the result is worked out from (the flow ratio a patch adjusts). */
    val reads: List<String> get() = emptyList()

    /** The settings to set, key to one value; null while the reading isn't usable. */
    fun values(current: Map<String, String>, printer: CalibrationPrinter): Map<String, String>?

    /** [values] as shown. */
    fun lines(current: Map<String, String>, printer: CalibrationPrinter): List<ResultLine>

    companion object {
        /** The result form for a test, starting from what it printed. */
        fun of(request: CalibrationRequest): ResultForm? {
            val f = request.filament
            return when (request.test) {
                CalibrationTest.TEMPERATURE_TOWER -> TemperatureResult(request.start, f)
                CalibrationTest.MAX_VOLUMETRIC_SPEED -> MaxFlowrateResult(request.start, request.step, filament = f)
                CalibrationTest.PA_TOWER -> PressureAdvanceResult(true, request.start, request.step, filament = f)
                CalibrationTest.PA_LINE, CalibrationTest.PA_PATTERN -> PressureAdvanceResult(false, request.start, request.step, filament = f)
                CalibrationTest.FLOW_RATE -> FlowRatioResult(request.linear, 0.0, f)
                CalibrationTest.RETRACTION -> RetractionResult(request.start, request.step, filament = f)
                CalibrationTest.CORNERING -> CorneringResult(request.start, f)
                CalibrationTest.INPUT_SHAPING_FREQUENCY ->
                    ShapingFrequencyResult(request.freqStartX, request.freqStartY, request.shaperType.ifEmpty { null }, f)
                CalibrationTest.INPUT_SHAPING_DAMPING -> ShapingDampingResult(request.start, request.start, f)
                CalibrationTest.VFA -> null
            }
        }

        /** A result form for [kind] without a test this run (printed earlier, say): the dialog's defaults. */
        fun defaults(kind: CalibrationKind, printer: CalibrationPrinter, filament: Int): ResultForm? =
            if (kind == CalibrationKind.VFA) null else of(CalibrationForm.defaults(kind, printer, filament).request(printer))

        fun kindOf(test: CalibrationTest) = when (test) {
            CalibrationTest.TEMPERATURE_TOWER -> CalibrationKind.TEMPERATURE
            CalibrationTest.MAX_VOLUMETRIC_SPEED -> CalibrationKind.MAX_FLOWRATE
            CalibrationTest.PA_TOWER, CalibrationTest.PA_LINE, CalibrationTest.PA_PATTERN -> CalibrationKind.PRESSURE_ADVANCE
            CalibrationTest.FLOW_RATE -> CalibrationKind.FLOW_RATIO
            CalibrationTest.RETRACTION -> CalibrationKind.RETRACTION
            CalibrationTest.CORNERING -> CalibrationKind.CORNERING
            CalibrationTest.INPUT_SHAPING_FREQUENCY -> CalibrationKind.INPUT_SHAPING_FREQUENCY
            CalibrationTest.INPUT_SHAPING_DAMPING -> CalibrationKind.INPUT_SHAPING_DAMPING
            CalibrationTest.VFA -> CalibrationKind.VFA
        }
    }
}

/** The best block's temperature. */
data class TemperatureResult(val temperature: Double, override val filament: Int = 0) : ResultForm {
    override val kind get() = CalibrationKind.TEMPERATURE

    override fun values(current: Map<String, String>, printer: CalibrationPrinter) =
        if (temperature in 155.0..500.0) mapOf("nozzle_temperature" to number(temperature, 0)) else null

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter) =
        values(current, printer).orEmpty().map { ResultLine(R.string.calibration_result_nozzle_temperature, it.value) }
}

/** The tower's speed rises [step] mm³/s per mm from [start]: the height where it starts failing gives the speed. */
data class MaxFlowrateResult(
    val start: Double,
    val step: Double,
    val height: Double = 0.0,
    override val filament: Int = 0,
) : ResultForm {
    override val kind get() = CalibrationKind.MAX_FLOWRATE
    val speed get() = start + height * step

    override fun values(current: Map<String, String>, printer: CalibrationPrinter) =
        if (height > 0 && step > 0) mapOf("filament_max_volumetric_speed" to number(speed, 1)) else null

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter) =
        values(current, printer).orEmpty().map { ResultLine(R.string.calibration_result_max_volumetric_speed, it.value) }
}

/**
 * The tower's pressure advance rises [step] per mm from [start] (the height of the
 * best corner gives it); the line and pattern tests print each value's number.
 */
data class PressureAdvanceResult(
    val byHeight: Boolean,
    val start: Double,
    val step: Double,
    val height: Double = 0.0,
    val value: Double = start,
    override val filament: Int = 0,
) : ResultForm {
    override val kind get() = CalibrationKind.PRESSURE_ADVANCE
    val pressureAdvance get() = if (byHeight) start + height * step else value

    override fun values(current: Map<String, String>, printer: CalibrationPrinter): Map<String, String>? {
        if (byHeight && height <= 0 || pressureAdvance < 0) return null
        return mapOf("enable_pressure_advance" to "1", "pressure_advance" to number(pressureAdvance, 4))
    }

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter) =
        values(current, printer)?.let { listOf(ResultLine(R.string.calibration_result_pressure_advance, it.getValue("pressure_advance"))) }.orEmpty()
}

/**
 * The best patch's modifier: Orca YOLO's adds to the flow ratio (its patches
 * print the ratio plus their value), passes 1 and 2 scale it by their percent.
 */
data class FlowRatioResult(val linear: Boolean, val modifier: Double, override val filament: Int = 0) : ResultForm {
    override val kind get() = CalibrationKind.FLOW_RATIO
    override val reads get() = listOf(FLOW_RATIO)

    override fun values(current: Map<String, String>, printer: CalibrationPrinter): Map<String, String>? {
        val old = current[FLOW_RATIO]?.toDoubleOrNull() ?: return null
        val new = if (linear) old + modifier else old * (100 + modifier) / 100
        return if (new > 0) mapOf(FLOW_RATIO to number(new, 4)) else null
    }

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter) =
        values(current, printer).orEmpty().map { ResultLine(R.string.calibration_result_flow_ratio, it.value) }

    private companion object {
        const val FLOW_RATIO = "filament_flow_ratio"
    }
}

/** The tower's retraction grows [step] per mm above its 0.4 mm base, from [start]: the first clean height gives it. */
data class RetractionResult(
    val start: Double,
    val step: Double,
    val height: Double = 0.0,
    override val filament: Int = 0,
) : ResultForm {
    override val kind get() = CalibrationKind.RETRACTION

    /** As the G-code generator stepped it: start + ⌊height − 0.4⌋ × step. */
    val length get() = start + floor(maxOf(0.0, height - 0.4)) * step

    override fun values(current: Map<String, String>, printer: CalibrationPrinter) =
        if (height > 0 && step > 0) mapOf("filament_retraction_length" to number(length, 2)) else null

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter) =
        values(current, printer).orEmpty().map { ResultLine(R.string.calibration_result_retraction_length, it.value) }
}

/** The cornering value of the best height: the printer's junction deviation, or its jerk on both axes. */
data class CorneringResult(val value: Double, override val filament: Int = 0) : ResultForm {
    override val kind get() = CalibrationKind.CORNERING

    override fun values(current: Map<String, String>, printer: CalibrationPrinter): Map<String, String>? {
        if (value <= 0) return null
        val text = number(value, 3)
        return if (printer.junctionDeviation) {
            mapOf("machine_max_junction_deviation" to text)
        } else {
            mapOf("machine_max_jerk_x" to text, "machine_max_jerk_y" to text)
        }
    }

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter): List<ResultLine> {
        val text = values(current, printer)?.values?.first() ?: return emptyList()
        return listOf(ResultLine(if (printer.junctionDeviation) R.string.calibration_result_junction_deviation else R.string.calibration_result_jerk, text))
    }
}

/** The frequency of least ringing on each axis (one on RepRapFirmware), with the shaper the test printed. */
data class ShapingFrequencyResult(
    val x: Double,
    val y: Double,
    val shaperType: String? = null,
    override val filament: Int = 0,
) : ResultForm {
    override val kind get() = CalibrationKind.INPUT_SHAPING_FREQUENCY

    override fun values(current: Map<String, String>, printer: CalibrationPrinter): Map<String, String>? {
        val yValue = if (printer.oneFrequencyRange) x else y
        if (x <= 0 || yValue <= 0) return null
        return buildMap {
            put("input_shaping_emit", "1")
            put("input_shaping_freq_x", number(x, 1))
            put("input_shaping_freq_y", number(yValue, 1))
            shaperType?.let { put("input_shaping_type", it) }
        }
    }

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter): List<ResultLine> {
        val values = values(current, printer) ?: return emptyList()
        return listOfNotNull(
            ResultLine(R.string.calibration_result_frequency_x, values.getValue("input_shaping_freq_x")),
            ResultLine(R.string.calibration_result_frequency_y, values.getValue("input_shaping_freq_y")),
            values["input_shaping_type"]?.let { ResultLine(R.string.calibration_shaper_type, it) },
        )
    }
}

/** The damping of least ringing on each axis (one on RepRapFirmware). */
data class ShapingDampingResult(val x: Double, val y: Double, override val filament: Int = 0) : ResultForm {
    override val kind get() = CalibrationKind.INPUT_SHAPING_DAMPING

    override fun values(current: Map<String, String>, printer: CalibrationPrinter): Map<String, String>? {
        val yValue = if (printer.oneFrequencyRange) x else y
        if (x !in 0.0..1.0 || yValue !in 0.0..1.0) return null
        return mapOf("input_shaping_emit" to "1", "input_shaping_damp_x" to number(x, 3), "input_shaping_damp_y" to number(yValue, 3))
    }

    override fun lines(current: Map<String, String>, printer: CalibrationPrinter): List<ResultLine> {
        val values = values(current, printer) ?: return emptyList()
        return listOf(
            ResultLine(R.string.calibration_result_damping_x, values.getValue("input_shaping_damp_x")),
            ResultLine(R.string.calibration_result_damping_y, values.getValue("input_shaping_damp_y")),
        )
    }
}

/** [value] to at most [decimals] places, without trailing zeros, as settings are typed. */
internal fun number(value: Double, decimals: Int): String =
    BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().let {
        if (it.signum() == 0) "0" else it.toPlainString()
    }
