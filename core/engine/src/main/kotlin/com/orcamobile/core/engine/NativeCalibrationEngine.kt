package com.orcamobile.core.engine

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.calibration.CalibrationEngine
import com.orcamobile.core.engine.jni.NativeEngine
import com.orcamobile.core.model.CalibrationPrinter
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationSetup
import com.orcamobile.core.model.PlateConfig
import com.orcamobile.core.model.ProjectSummary
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** [CalibrationEngine] over the bridge's calibration tests (native/bridge/src/Calibration.cpp). */
@Singleton
class NativeCalibrationEngine @Inject constructor(
    private val environment: EngineEnvironment,
    private val registry: NativeProjectRegistry,
    private val dispatchers: CoroutineDispatchers,
) : CalibrationEngine {

    override suspend fun printer(config: PlateConfig, filament: Int): Result<CalibrationPrinter> = withContext(dispatchers.io) {
        runCatching {
            ready()
            val keys = config.overrides.keys.toTypedArray()
            val values = keys.map { config.overrides.getValue(it) }.toTypedArray()
            EngineJson.calibrationPrinter(NativeEngine.nativeCalibrationPrinter(EngineJson.encode(config.presets), keys, values, filament)).getOrThrow()
        }
    }

    private fun ready() {
        if (!BuildConfig.NATIVE_ENGINE_BUNDLED) throw EngineException("This build does not include the native engine.")
        NativeEngine.loadError?.let { throw EngineException(it) }
        environment.ensureInitialized()
    }

    override suspend fun create(request: CalibrationRequest, config: PlateConfig): Result<CalibrationSetup> = withContext(dispatchers.io) {
        runCatching {
            ready()
            val keys = config.overrides.keys.toTypedArray()
            val values = keys.map { config.overrides.getValue(it) }.toTypedArray()
            val payload = NativeEngine.nativeCalibrationCreate(EngineJson.encodeCalibration(request), EngineJson.encode(config.presets), keys, values)
            val loaded = EngineJson.calibration(payload).getOrThrow()
            val id = registry.register(loaded.project.handle)
            CalibrationSetup(ProjectSummary(id, loaded.name, loaded.project.objects), loaded.settings, loaded.name, loaded.notes)
        }
    }
}
