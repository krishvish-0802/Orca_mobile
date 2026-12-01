package com.orcamobile.core.domain.calibration

import com.orcamobile.core.domain.settings.PrintSettingsRepository
import com.orcamobile.core.model.PlateConfig
import com.orcamobile.core.model.PresetSelection
import javax.inject.Inject

/**
 * Ends a calibration test: its settings go back to what they were, and the
 * result read off the print becomes an unsaved change to the filament or
 * printer preset (to save there, as the desktop's tests leave it to the user).
 */
class FinishCalibrationUseCase @Inject constructor(
    private val engine: CalibrationEngine,
    private val printSettings: PrintSettingsRepository,
    private val runs: CalibrationRuns,
    private val start: StartCalibrationUseCase,
) {
    /** [keys]' current values for [filament], without the test's settings. */
    suspend fun values(filament: Int, keys: List<String>): Result<Map<String, String>> = start.selection().mapCatching { selection ->
        if (keys.isEmpty()) return@mapCatching emptyMap()
        engine.values(PlateConfig(selection, restored(selection)), filament, keys).getOrThrow()
    }

    /** Puts the test's settings back and keeps [result] (key to one value) for [filament]; the changes made. */
    suspend fun save(result: Map<String, String>, filament: Int): Result<Map<String, String>> = start.selection().mapCatching { selection ->
        val restored = restored(selection)
        val changes = engine.apply(PlateConfig(selection, restored), filament, result).getOrThrow()
        printSettings.replace(selection, restored + changes)
        runs.finish()
        changes
    }

    /** Puts the test's settings back without a result. */
    suspend fun restore(): Result<Unit> = start.selection().mapCatching { selection ->
        printSettings.replace(selection, restored(selection))
        runs.finish()
    }

    /** The unsaved changes with the running test's put back (as they are, for another selection). */
    private suspend fun restored(selection: PresetSelection): Map<String, String> {
        val edits = printSettings.editsFor(selection)
        val run = runs.current.value?.takeIf { it.selection == selection } ?: return edits
        val out = edits.toMutableMap()
        for ((key, before) in run.replaced) if (before == null) out.remove(key) else out[key] = before
        return out
    }
}
