package com.orcamobile.core.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orcamobile.core.engine.jni.NativeEngine
import com.orcamobile.core.engine.jni.NativeProgressListener
import com.orcamobile.core.engine.resources.EngineResources
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationTest
import com.orcamobile.core.model.PresetSelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Every calibration test, with the desktop dialogs' default ranges, on the
 * Centauri Carbon: it builds, slices, and its G-code steps through the range
 * as the desktop's does.
 */
@RunWith(AndroidJUnit4::class)
class NativeCalibrationDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val work = File(context.cacheDir, "calibration-test").apply { mkdirs() }
    private val vendor = "Elegoo"
    private val printer = "Elegoo Centauri Carbon 0.4 nozzle"
    private val handles = mutableListOf<Long>()

    @Before
    fun setUp() {
        assertNull("The engine library failed to load", NativeEngine.loadError)
        EngineEnvironment(context, EngineResources(context)).ensureInitialized()
    }

    @After
    fun tearDown() {
        handles.forEach(NativeEngine::nativeProjectRelease)
    }

    private fun selection(): PresetSelection {
        val compatible = EngineJson.compatiblePresets(NativeEngine.nativeCompatiblePresets(vendor, printer)).getOrThrow()
        return PresetSelection(vendor, printer, requireNotNull(compatible.defaultProcess), listOf(requireNotNull(compatible.defaultFilament)))
    }

    /** The test built and sliced as the app does it: its changes applied over the presets. */
    private fun sliced(request: CalibrationRequest): Pair<EngineJson.CalibrationLoaded, String> {
        val presets = EngineJson.encode(selection())
        val loaded = EngineJson.calibration(
            NativeEngine.nativeCalibrationCreate(EngineJson.encodeCalibration(request), presets, emptyArray(), emptyArray()),
        ).getOrThrow()
        handles += loaded.project.handle
        assertTrue("${request.test} has no objects", loaded.project.objects.isNotEmpty())
        val gcode = File(work, "${request.test.wire}.gcode")
        val keys = loaded.settings.keys.toTypedArray()
        val values = keys.map { loaded.settings.getValue(it) }.toTypedArray()
        val result = EngineJson.sliceResult(
            NativeEngine.nativeSliceProject(loaded.project.handle, gcode.path, presets, keys, values, Quiet, 0L),
            gcode.path,
        )
        assertTrue("${request.test} didn't slice: $result", gcode.exists() && gcode.length() > 0)
        return loaded to gcode.readText()
    }

    private fun count(gcode: String, pattern: String) = Regex(pattern, RegexOption.MULTILINE).findAll(gcode).count()

    private fun pressureAdvances(gcode: String) =
        Regex("""^(?:SET_PRESSURE_ADVANCE ADVANCE=|M900 K)([0-9.]+)""", RegexOption.MULTILINE).findAll(gcode)
            .map { it.groupValues[1].toDouble() }.toSet()

    @Test
    fun pressureAdvanceLinesStepThroughTheRange() {
        val (_, gcode) = sliced(CalibrationRequest(CalibrationTest.PA_LINE, start = 0.0, end = 0.1, step = 0.002))
        assertTrue("Too few pressure advance values: ${pressureAdvances(gcode)}", pressureAdvances(gcode).size >= 20)
    }

    @Test
    fun pressureAdvancePatternPrintsOneTestPerSpeedAndAcceleration() {
        val request = CalibrationRequest(
            CalibrationTest.PA_PATTERN, start = 0.0, end = 0.08, step = 0.005,
            speeds = listOf(100.0, 200.0), accelerations = listOf(5000.0),
        )
        val (loaded, gcode) = sliced(request)
        assertEquals(listOf("pa_pattern_100_5000", "pa_pattern_200_5000"), loaded.project.objects.map { it.name }.sorted())
        assertTrue("Too few pressure advance values: ${pressureAdvances(gcode)}", pressureAdvances(gcode).size >= 10)
    }

    @Test
    fun pressureAdvanceTowerRisesWithTheLayers() {
        val (loaded, gcode) = sliced(CalibrationRequest(CalibrationTest.PA_TOWER, start = 0.0, end = 0.1, step = 0.002))
        assertTrue(pressureAdvances(gcode).size >= 20)
        assertEquals("0", loaded.settings["max_volumetric_extrusion_rate_slope"])
    }

    @Test
    fun flowRatePassesPrintEachPatch() {
        for (pass in 1..2) {
            val (loaded, _) = sliced(CalibrationRequest(CalibrationTest.FLOW_RATE, pass = pass))
            assertTrue("Pass $pass has ${loaded.project.objects.size} patches", loaded.project.objects.size >= 5)
        }
        val (yolo, _) = sliced(CalibrationRequest(CalibrationTest.FLOW_RATE, pass = 1, linear = true))
        assertEquals("Orca YOLO Flow Calibration", yolo.name)
    }

    @Test
    fun temperatureTowerCoolsBlockByBlock() {
        val (loaded, gcode) = sliced(CalibrationRequest(CalibrationTest.TEMPERATURE_TOWER, start = 230.0, end = 190.0, step = 5.0))
        val temperatures = Regex("""^M104 S(\d+)""", RegexOption.MULTILINE).findAll(gcode).map { it.groupValues[1].toInt() }.toSet()
        assertTrue("Temperatures: $temperatures", temperatures.containsAll(listOf(230, 210, 190)))
        assertEquals("230", loaded.settings["nozzle_temperature"])
    }

    @Test
    fun maxVolumetricSpeedIsAVase() {
        val (loaded, _) = sliced(CalibrationRequest(CalibrationTest.MAX_VOLUMETRIC_SPEED, start = 5.0, end = 20.0, step = 0.5))
        assertEquals("1", loaded.settings["spiral_mode"])
    }

    @Test
    fun vfaTowerSlices() {
        val (loaded, _) = sliced(CalibrationRequest(CalibrationTest.VFA, start = 40.0, end = 200.0, step = 10.0))
        assertEquals("VFA test", loaded.name)
    }

    @Test
    fun retractionTowerStepsTheLength() {
        val (_, gcode) = sliced(CalibrationRequest(CalibrationTest.RETRACTION, start = 0.0, end = 2.0, step = 0.1))
        assertTrue(count(gcode, "^; Calib_Retraction_tower:") > 10)
    }

    @Test
    fun inputShapingTestsSetTheShaper() {
        val frequency = CalibrationRequest(
            CalibrationTest.INPUT_SHAPING_FREQUENCY, start = 0.15,
            freqStartX = 15.0, freqEndX = 110.0, freqStartY = 15.0, freqEndY = 110.0,
        )
        val damping = CalibrationRequest(
            CalibrationTest.INPUT_SHAPING_DAMPING, start = 0.0, end = 0.4, freqStartX = 50.0, freqStartY = 50.0,
        )
        for (request in listOf(frequency, damping)) {
            val (_, gcode) = sliced(request)
            assertTrue("${request.test} sets no shaper", count(gcode, "^(?:SET_INPUT_SHAPER|M593)") > 10)
        }
    }

    @Test
    fun corneringTowerSlices() {
        val (loaded, _) = sliced(CalibrationRequest(CalibrationTest.CORNERING, start = 1.0, end = 15.0, step = 1.0))
        assertEquals("Cornering test", loaded.name)
    }

    private object Quiet : NativeProgressListener {
        override fun onProgress(percent: Int, message: String) = Unit
    }
}
