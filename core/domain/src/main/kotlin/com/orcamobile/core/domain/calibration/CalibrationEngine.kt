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
}
