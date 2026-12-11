package com.orcamobile.core.domain.project

import com.orcamobile.core.model.HistoryAction
import com.orcamobile.core.model.HistoryState
import com.orcamobile.core.model.ModelObjectInfo
import com.orcamobile.core.model.PlateConfig
import com.orcamobile.core.model.PrimitiveShape
import com.orcamobile.core.model.ProjectId
import com.orcamobile.core.model.ProjectPresets
import com.orcamobile.core.model.ProjectSummary

/** Models loaded into the engine. A loaded project holds memory until [release]. */
interface ProjectRepository {
    suspend fun load(path: String): Result<ProjectSummary>

    /** Several files' objects on one plate (the first file's project, the others added); not arranged. */
    suspend fun loadAll(paths: List<String>): Result<ProjectSummary> =
        if (paths.size == 1) load(paths.single()) else Result.failure(UnsupportedOperationException("Opening several files at once"))

    /** A project with nothing on it yet ([name] in place of a file): an empty plate to add objects to. */
    suspend fun createEmpty(name: String): Result<ProjectSummary> =
        Result.failure(UnsupportedOperationException("Empty plates need the engine"))

    /** The files' objects added to the project as objects of their own, set down at (x, y); its objects after. */
    suspend fun addFiles(id: ProjectId, paths: List<String>, x: Double, y: Double): Result<List<ModelObjectInfo>> =
        Result.failure(UnsupportedOperationException("Adding objects needs the engine"))

    /** A new object of [shape], [sizeMm] across, set down at (x, y); the project's objects after. */
    suspend fun addShape(id: ProjectId, shape: PrimitiveShape, sizeMm: Double, x: Double, y: Double): Result<List<ModelObjectInfo>> =
        Result.failure(UnsupportedOperationException("Adding objects needs the engine"))

    /** Places the project's objects together around (x, y) on the bed. */
    suspend fun centerOn(id: ProjectId, x: Double, y: Double)

    /**
     * The filaments changed: filament [removed] (0-based) was taken away, when
     * not null, and [count] are left. Objects, parts and painting on a filament
     * that is gone fall back to the first; later ones move down.
     */
    suspend fun filamentsChanged(id: ProjectId, removed: Int?, count: Int) = Unit

    /**
     * The project's undo history: [HistoryAction.RECORD] keeps it as it is now
     * (after each change, and once when opened), UNDO goes back a step and REDO
     * forward. Steps cover its objects, parts, paint, object settings and plates.
     */
    suspend fun history(id: ProjectId, action: HistoryAction): Result<HistoryState> =
        Result.success(HistoryState(emptyList(), changed = false, canUndo = false, canRedo = false))

    /**
     * Saves the project as the desktop's project file (.3mf) at [path], with the
     * settings of [config] (presets and changes) so it opens with them.
     */
    suspend fun save(id: ProjectId, path: String, config: PlateConfig): Result<Unit> =
        Result.failure(UnsupportedOperationException("Saving projects needs the engine"))

    /** The presets the project file was saved with, over [vendor]'s; null for a file without them. */
    suspend fun savedPresets(id: ProjectId, vendor: String): Result<ProjectPresets?> = Result.success(null)

    fun release(id: ProjectId)
}
