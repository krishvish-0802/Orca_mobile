package com.orcamobile.core.domain.calibration

import com.orcamobile.core.model.CalibrationPrinter
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationSetup
import com.orcamobile.core.model.PlateConfig

/** Builds calibration tests as the desktop does (native/bridge/src/Calibration.cpp). */
interface CalibrationEngine {
    /** The test for [request] with the presets and changes of [config]; the project is loaded, as one opened. */
    suspend fun create(request: CalibrationRequest, config: PlateConfig): Result<CalibrationSetup>

    /** What the forms offer with the presets and changes of [config], filament [filament] (0-based). */
    suspend fun printer(config: PlateConfig, filament: Int): Result<CalibrationPrinter>

    /** [keys]' values with [config] for filament [filament] (a printer setting's first value). */
    suspend fun values(config: PlateConfig, filament: Int, keys: List<String>): Result<Map<String, String>>

    /**
     * A result: each of [values] (one value, as typed) set over [config] as the
     * desktop sets it, a filament setting for [filament] only. The changes to store.
     */
    suspend fun apply(config: PlateConfig, filament: Int, values: Map<String, String>): Result<Map<String, String>>
}
