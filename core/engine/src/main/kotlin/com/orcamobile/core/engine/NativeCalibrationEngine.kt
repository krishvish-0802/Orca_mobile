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
            val (keys, values) = overrides(config)
            EngineJson.calibrationPrinter(NativeEngine.nativeCalibrationPrinter(EngineJson.encode(config.presets), keys, values, filament)).getOrThrow()
        }
    }

    override suspend fun values(config: PlateConfig, filament: Int, keys: List<String>): Result<Map<String, String>> = withContext(dispatchers.io) {
        runCatching {
            ready()
            val (names, values) = overrides(config)
            EngineJson.stringMap(
                NativeEngine.nativeCalibrationValues(EngineJson.encode(config.presets), names, values, filament, keys.toTypedArray()),
            ).getOrThrow()
        }
    }

    override suspend fun apply(config: PlateConfig, filament: Int, values: Map<String, String>): Result<Map<String, String>> =
        withContext(dispatchers.io) {
            runCatching {
                ready()
                val (names, current) = overrides(config)
                EngineJson.calibrationChanges(
                    NativeEngine.nativeCalibrationApply(EngineJson.encode(config.presets), names, current, filament, EngineJson.encodeStringMap(values)),
                ).getOrThrow()
            }
        }

    private fun overrides(config: PlateConfig): Pair<Array<String>, Array<String>> {
        val keys = config.overrides.keys.toTypedArray()
        return keys to keys.map { config.overrides.getValue(it) }.toTypedArray()
    }

    private fun ready() {
        if (!BuildConfig.NATIVE_ENGINE_BUNDLED) throw EngineException("This build does not include the native engine.")
        NativeEngine.loadError?.let { throw EngineException(it) }
        environment.ensureInitialized()
    }

    override suspend fun create(request: CalibrationRequest, config: PlateConfig): Result<CalibrationSetup> = withContext(dispatchers.io) {
        runCatching {
            ready()
            val (keys, values) = overrides(config)
            val payload = NativeEngine.nativeCalibrationCreate(EngineJson.encodeCalibration(request), EngineJson.encode(config.presets), keys, values)
            val loaded = EngineJson.calibration(payload).getOrThrow()
            val id = registry.register(loaded.project.handle)
            CalibrationSetup(ProjectSummary(id, loaded.name, loaded.project.objects), loaded.settings, loaded.name, loaded.notes)
        }
    }
}
