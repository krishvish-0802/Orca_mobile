package com.orcamobile.core.model

/** The desktop's calibration tests (its Calibration menu), by the name the engine knows them. */
enum class CalibrationTest(val wire: String) {
    PA_LINE("pa_line"),
    PA_PATTERN("pa_pattern"),
    PA_TOWER("pa_tower"),
    FLOW_RATE("flow_rate"),
    TEMPERATURE_TOWER("temperature_tower"),
    MAX_VOLUMETRIC_SPEED("max_volumetric_speed"),
    VFA("vfa"),
    RETRACTION("retraction"),
    INPUT_SHAPING_FREQUENCY("input_shaping_frequency"),
    INPUT_SHAPING_DAMPING("input_shaping_damping"),
    CORNERING("cornering"),
}

/**
 * A calibration test's parameters, as the desktop's calibration dialogs fill
 * them (libslic3r's Calib_Params). Each test reads the ones it has.
 */
data class CalibrationRequest(
    val test: CalibrationTest,
    val start: Double = 0.0,
    val end: Double = 1.0,
    val step: Double = 0.1,
    val printNumbers: Boolean = false,
    /** Pressure advance pattern: a test per speed × acceleration; empty for the profile's. */
    val speeds: List<Double> = emptyList(),
    val accelerations: List<Double> = emptyList(),
    /** Input shaping frequency ranges per axis (Hz). */
    val freqStartX: Double = 0.0,
    val freqEndX: Double = 1.0,
    val freqStartY: Double = 0.0,
    val freqEndY: Double = 1.0,
    /** Which tower (ringing tower 0, fast tower 1, SCV 2 for cornering). */
    val testModel: Int = 0,
    val shaperType: String = "",
    val vfaLayerHeight: Double = 0.0,
    val nozzleBasedResize: Boolean = true,
    /** VFA: reach an end speed beyond the max volumetric speed by a lower layer height (or end speed). */
    val autoAdjust: Boolean = true,
    /** Flow rate: pass 1 or 2; [linear] for Orca YOLO. */
    val pass: Int = 1,
    val linear: Boolean = false,
    /** Flow rate's top surface: Archimedean chords by default, as the desktop's dialog. */
    val topPattern: String = "archimedeanchords",
    /** 0-based filament the test prints with. */
    val filament: Int = 0,
)

/** What the calibration forms offer for the chosen printer, as the desktop's dialogs read it. */
data class CalibrationPrinter(
    val gcodeFlavor: String = "marlin2",
    /** Corners by junction deviation (mm) rather than jerk (mm/s). */
    val junctionDeviation: Boolean = false,
    /** RepRapFirmware: one frequency range for both axes. */
    val oneFrequencyRange: Boolean = false,
    val shaperTypes: List<String> = listOf("Default"),
    /** The filament's recommended range, for the temperature tower. */
    val temperatureStart: Int = 230,
    val temperatureEnd: Int = 190,
)

/** A calibration test, ready on the plate: its project, and the settings it changes (to apply as unsaved changes). */
data class CalibrationSetup(
    val project: ProjectSummary,
    val settings: Map<String, String>,
    val name: String,
    val notes: List<String>,
)
