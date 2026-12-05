package com.orcamobile.core.engine

import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orcamobile.core.engine.jni.NativeEngine
import com.orcamobile.core.engine.jni.NativeProgressListener
import com.orcamobile.core.engine.resources.EngineResources
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationTest
import com.orcamobile.core.model.PresetSelection
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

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
        val values = pressureAdvances(gcode)
        assertTrue("Pressure advance values: $values", values.size >= 10 && values.all { it in 0.0..0.0801 })
        assertTrue(count(gcode, "^; start pressure advance pattern for layer") > 2)
    }

    @Test
    fun pressureAdvanceTowerRisesWithTheLayers() {
        val (_, gcode) = sliced(CalibrationRequest(CalibrationTest.PA_TOWER, start = 0.0, end = 0.1, step = 0.002))
        val values = pressureAdvances(gcode)
        assertTrue("Pressure advance values: $values", values.size >= 20 && values.all { it in 0.0..0.1001 })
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
    fun theGcodeCarriesThePrinterProfilesPictures() {
        val (_, gcode) = sliced(CalibrationRequest(CalibrationTest.TEMPERATURE_TOWER, start = 230.0, end = 190.0, step = 5.0))
        // As the profile asks: the Centauri Carbon's is one 144×144 PNG.
        val blocks = Regex("""^; thumbnail begin (\d+)x(\d+) \d+\n((?:; .*\n)+?); thumbnail end""", RegexOption.MULTILINE).findAll(gcode).toList()
        assertEquals(listOf(144 to 144), blocks.map { it.groupValues[1].toInt() to it.groupValues[2].toInt() })
        for (block in blocks) {
            val size = block.groupValues[1].toInt()
            val png = Base64.decode(block.groupValues[3].lines().joinToString("") { it.removePrefix("; ") }, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size)
            assertEquals(size, bitmap.width)
            // A transparent background, the tower drawn on it.
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            val opaque = (0 until size step 2).sumOf { y -> (0 until size step 2).count { x -> Color.alpha(bitmap.getPixel(x, y)) > 0 } }
            assertTrue("The model covers $opaque samples", opaque > size * size / 4 / 20)
        }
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
    fun vfaBeyondTheMaxVolumetricSpeedLowersTheLayerHeightOrEndSpeed() {
        val (loaded, _) = sliced(CalibrationRequest(CalibrationTest.VFA, start = 40.0, end = 600.0, step = 20.0))
        assertTrue("No note: ${loaded.notes}", loaded.notes.single().contains("maximum volumetric speed"))
        val (kept, _) = sliced(CalibrationRequest(CalibrationTest.VFA, start = 40.0, end = 600.0, step = 20.0, autoAdjust = false))
        assertTrue(kept.notes.single().contains("upper blocks will print at that speed"))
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

    @Test
    fun aResultIsSetForItsFilamentOnly() {
        val one = selection()
        val two = EngineJson.encode(one.copy(filaments = one.filaments + one.filaments))
        val ratio = EngineJson.stringMap(
            NativeEngine.nativeCalibrationValues(two, emptyArray(), emptyArray(), 1, arrayOf("filament_flow_ratio", "nozzle_diameter", "no_such_key")),
        ).getOrThrow()
        assertEquals(setOf("filament_flow_ratio", "nozzle_diameter"), ratio.keys)
        assertTrue(ratio.getValue("filament_flow_ratio").toDouble() > 0)

        val changes = EngineJson.calibrationChanges(
            NativeEngine.nativeCalibrationApply(
                two, emptyArray(), emptyArray(), 1,
                EngineJson.encodeStringMap(mapOf("pressure_advance" to "0.042", "machine_max_jerk_x" to "8")),
            ),
        ).getOrThrow()
        // The second filament's value only; a printer vector's every value (normal and silent modes).
        val advances = changes.getValue("pressure_advance").split(',')
        assertEquals(2, advances.size)
        assertEquals("0.042", advances[1])
        assertTrue(changes.getValue("machine_max_jerk_x").split(',').all { it == "8" })

        val refused = EngineJson.calibrationChanges(
            NativeEngine.nativeCalibrationApply(two, emptyArray(), emptyArray(), 0, EngineJson.encodeStringMap(mapOf("pressure_advance" to "fast"))),
        )
        assertTrue(refused.isFailure)
    }

    private object Quiet : NativeProgressListener {
        override fun onProgress(percent: Int, message: String) = Unit
    }
}
