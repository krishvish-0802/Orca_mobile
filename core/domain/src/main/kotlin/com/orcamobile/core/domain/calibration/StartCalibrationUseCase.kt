package com.orcamobile.core.domain.calibration

import com.orcamobile.core.domain.presets.PresetPicker
import com.orcamobile.core.domain.project.OpenedProjects
import com.orcamobile.core.domain.settings.PrintSettingsRepository
import com.orcamobile.core.model.CalibrationPrinter
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.PlateConfig
import com.orcamobile.core.model.PresetSelection
import javax.inject.Inject

/** A calibration test started: the path to open the plate with, and what the engine noted (defaults it chose). */
data class StartedCalibration(val path: String, val name: String, val notes: List<String>)

/**
 * Starts a calibration test as the desktop's Calibration menu does: the test is
 * built with the chosen presets and their unsaved changes, and the settings it
 * needs become unsaved changes too (the desktop edits its presets the same way,
 * so they show, and can be reverted, in the settings).
 */
class StartCalibrationUseCase @Inject constructor(
    private val engine: CalibrationEngine,
    private val picker: PresetPicker,
    private val printSettings: PrintSettingsRepository,
    private val opened: OpenedProjects,
    private val runs: CalibrationRuns,
) {
    /** The chosen presets, or a failure saying a printer is needed. */
    suspend fun selection(): Result<PresetSelection> {
        picker.load()
        val selection = picker.choices.value.selection ?: return Result.failure(IllegalStateException("Choose a printer, process and filament first."))
        return Result.success(selection)
    }

    suspend fun printer(filament: Int): Result<CalibrationPrinter> = selection().mapCatching { selection ->
        engine.printer(PlateConfig(selection, printSettings.editsFor(selection)), filament).getOrThrow()
    }

    suspend operator fun invoke(request: CalibrationRequest): Result<StartedCalibration> = selection().mapCatching { selection ->
        val edits = printSettings.editsFor(selection)
        val setup = engine.create(request, PlateConfig(selection, edits)).getOrThrow()
        for ((key, value) in setup.settings) printSettings.set(selection, key, value)
        runs.start(CalibrationRun(request, setup.name, selection, setup.settings.keys.associateWith { edits[it] }))
        StartedCalibration(opened.offer(setup.project), setup.name, setup.notes)
    }
}
