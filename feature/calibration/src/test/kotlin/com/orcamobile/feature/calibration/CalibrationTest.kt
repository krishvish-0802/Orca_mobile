package com.orcamobile.feature.calibration

import com.orcamobile.core.domain.calibration.CalibrationEngine
import com.orcamobile.core.domain.calibration.CalibrationRuns
import com.orcamobile.core.domain.calibration.FinishCalibrationUseCase
import com.orcamobile.core.domain.calibration.StartCalibrationUseCase
import com.orcamobile.core.domain.engine.PresetCatalog
import com.orcamobile.core.domain.model.UserSettingsRepository
import com.orcamobile.core.domain.presets.PresetPicker
import com.orcamobile.core.domain.project.OpenedProjects
import com.orcamobile.core.domain.settings.PrintSettingsRepository
import com.orcamobile.core.model.BedShape
import com.orcamobile.core.model.CalibrationPrinter
import com.orcamobile.core.model.CalibrationRequest
import com.orcamobile.core.model.CalibrationSetup
import com.orcamobile.core.model.CalibrationTest
import com.orcamobile.core.model.CompatiblePresets
import com.orcamobile.core.model.PlateConfig
import com.orcamobile.core.model.PresetSelection
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.model.ProjectId
import com.orcamobile.core.model.ProjectSummary
import com.orcamobile.core.model.SettingsEdits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CalibrationTest {

    private val marlin = CalibrationPrinter(gcodeFlavor = "marlin2", shaperTypes = listOf("ZV"))
    private val klipper = CalibrationPrinter(gcodeFlavor = "klipper", shaperTypes = listOf("Default", "ZV", "MZV"))
    private val junction = marlin.copy(junctionDeviation = true)
    private val reprap = CalibrationPrinter(gcodeFlavor = "reprapfirmware", oneFrequencyRange = true, shaperTypes = listOf("Default", "MZV"))

    // --- the dialogs ---------------------------------------------------------

    @Test
    fun `pressure advance ranges follow the method and extruder as the desktop's reset_params`() {
        val tower = PressureAdvanceForm.of(PaMethod.TOWER, bowden = false)
        assertEquals(Triple(0.0, 0.1, 0.002), Triple(tower.start, tower.end, tower.step))
        assertEquals(false, tower.printNumbers)
        val pattern = tower.with(method = PaMethod.PATTERN)
        assertEquals(0.08 to 0.005, pattern.end to pattern.step)
        assertEquals(1.0 to 0.05, pattern.with(bowden = true).let { it.end to it.step })
        val line = tower.with(method = PaMethod.LINE, bowden = true)
        assertEquals(1.0 to 0.02, line.end to line.step)
        assertTrue(line.printNumbers && line.numbersChoosable)
    }

    @Test
    fun `the pattern's speeds and accelerations parse as the desktop's ParseStringValues`() {
        assertEquals(listOf(1000.0, 5000.0), PressureAdvanceForm.parseValues("1000, 5000"))
        assertEquals(listOf(50.0), PressureAdvanceForm.parseValues("50 0 -3"))
        assertEquals(listOf(100.0), PressureAdvanceForm.parseValues("100,x,200"))

        val swapped = PressureAdvanceForm.of(PaMethod.PATTERN, bowden = false).copy(accelerations = "100", speeds = "200")
        assertEquals(R.string.calibration_problem_pa_swapped, swapped.problem(marlin)?.message)
        val request = swapped.copy(accelerations = "5000", speeds = "100,200").request(marlin)
        assertEquals(CalibrationTest.PA_PATTERN, request.test)
        assertEquals(listOf(100.0, 200.0) to listOf(5000.0), request.speeds to request.accelerations)
        // Other methods take no lists, whatever was typed.
        assertTrue(swapped.with(method = PaMethod.LINE).request(marlin).speeds.isEmpty())
    }

    @Test
    fun `ranges are checked as each dialog checks them`() {
        assertNotNull(PressureAdvanceForm.of(PaMethod.TOWER, false).copy(end = 0.001).problem(marlin))
        assertNull(TemperatureForm(230.0, 190.0).problem(marlin))
        assertNotNull(TemperatureForm(230.0, 228.0).problem(marlin))
        assertNotNull(TemperatureForm(510.0, 190.0).problem(marlin))
        assertNotNull(MaxFlowrateForm(start = 0.0).problem(marlin))
        assertNotNull(VfaForm(start = 10.0).problem(marlin))
        assertNull(RetractionForm().problem(marlin))
        assertNotNull(RetractionForm(end = 0.05).problem(marlin))
        assertNotNull(ShapingFrequencyForm(damping = 1.0).problem(klipper))
        assertNotNull(ShapingFrequencyForm(startY = 120.0).problem(klipper))
        // RepRapFirmware shapes both axes as one: Y isn't asked.
        assertNull(ShapingFrequencyForm(startY = 120.0).problem(reprap))
        assertNotNull(ShapingDampingForm(start = 0.5).problem(klipper))
    }

    @Test
    fun `cornering is junction deviation on Marlin with it set, jerk otherwise`() {
        val jerk = CorneringForm.of(marlin)
        assertEquals(1.0 to 15.0, jerk.start to jerk.end)
        assertNull(jerk.problem(marlin))
        assertEquals(20.0, jerk.copy(end = 25.0).highValues(marlin))

        val jd = CorneringForm.of(junction)
        assertEquals(0.0 to 0.25, jd.start to jd.end)
        val tooHigh = jd.copy(end = 0.4).problem(junction)
        assertEquals(listOf<Any>("0.300"), tooHigh?.args)
        assertEquals(2, jd.copy(model = TowerModel.SCV_V2).request(junction).testModel)
    }

    @Test
    fun `flow ratio types map to the desktop's pass and linear flags`() {
        val yolo = FlowRatioForm().request(marlin)
        assertEquals(Triple(1, true, "archimedeanchords"), Triple(yolo.pass, yolo.linear, yolo.topPattern))
        val fine = FlowRatioForm(FlowType.PASS_2, TopPattern.MONOTONIC).request(marlin)
        assertEquals(Triple(2, false, "monotonic"), Triple(fine.pass, fine.linear, fine.topPattern))
        assertEquals(2 to true, FlowRatioForm(FlowType.YOLO_PERFECTIONIST).request(marlin).let { it.pass to it.linear })
    }

    @Test
    fun `input shaping takes the printer's shapers, and one range on RepRapFirmware`() {
        val frequency = ShapingFrequencyForm(startX = 20.0, endX = 90.0, startY = 30.0, endY = 100.0).request(reprap)
        assertEquals(listOf(20.0, 90.0, 20.0, 90.0), listOf(frequency.freqStartX, frequency.freqEndX, frequency.freqStartY, frequency.freqEndY))
        assertEquals("Default", frequency.shaperType)
        assertEquals("MZV", ShapingDampingForm(shaperType = "MZV").request(klipper).shaperType)
        // A shaper another printer had isn't sent.
        assertEquals("ZV", ShapingDampingForm(shaperType = "MZV").request(marlin).shaperType)
        assertEquals(1, ShapingFrequencyForm(model = TowerModel.FAST_TOWER).request(klipper).testModel)
    }

    // --- the screen ------------------------------------------------------------

    private val selection = PresetSelection("V", "Printer", "Process", listOf("PLA", "PETG"))

    private class FakeCatalog : PresetCatalog {
        override suspend fun vendors() = Result.success(listOf("V"))
        override suspend fun printers(vendor: String) = Result.success(listOf("Printer"))
        override suspend fun compatiblePresets(vendor: String, printer: String) =
            Result.success(CompatiblePresets(listOf("Process"), listOf("PLA", "PETG"), "Process", "PLA"))
        override suspend fun bedShape(vendor: String, printer: String) = Result.success(BedShape(emptyList(), 250.0))
    }

    private class FakeSettings(private val saved: PresetSelection?) : UserSettingsRepository {
        override suspend fun presetSelection() = saved
        override suspend fun savePresetSelection(selection: PresetSelection) = Unit
        override suspend fun printStartOptions() = PrintStartOptions()
        override suspend fun savePrintStartOptions(options: PrintStartOptions) = Unit
    }

    private class FakeEdits : PrintSettingsRepository {
        val values = mutableMapOf<String, String>()
        override val edits = MutableStateFlow(SettingsEdits(null, emptyMap()))
        override suspend fun editsFor(selection: PresetSelection?) = values.toMap()
        override suspend fun set(selection: PresetSelection?, key: String, value: String) { values[key] = value }
        override suspend fun reset(selection: PresetSelection?, key: String) { values.remove(key) }
        override suspend fun resetAll() = values.clear()
    }

    private inner class FakeEngine : CalibrationEngine {
        val requests = mutableListOf<Pair<CalibrationRequest, PlateConfig>>()
        var setupResult: Result<CalibrationSetup>? = null

        override suspend fun create(request: CalibrationRequest, config: PlateConfig): Result<CalibrationSetup> {
            requests += request to config
            return setupResult ?: Result.success(
                CalibrationSetup(
                    ProjectSummary(ProjectId("p1"), "Pressure Advance Test", emptyList()),
                    mapOf("wipe" to "0"),
                    "Pressure Advance Test",
                    listOf("No speeds provided"),
                ),
            )
        }

        val applied = mutableListOf<Triple<PlateConfig, Int, Map<String, String>>>()

        override suspend fun values(config: PlateConfig, filament: Int, keys: List<String>) =
            Result.success(mapOf("filament_flow_ratio" to "0.98").filterKeys { it in keys })

        override suspend fun apply(config: PlateConfig, filament: Int, values: Map<String, String>): Result<Map<String, String>> {
            applied += Triple(config, filament, values)
            return Result.success(values.mapValues { (_, v) -> if (filament == 1) "0.98,$v" else v })
        }

        override suspend fun printer(config: PlateConfig, filament: Int) =
            Result.success(klipper.copy(temperatureStart = if (filament == 1) 250 else 220, temperatureEnd = if (filament == 1) 220 else 190))
    }

    private val engine = FakeEngine()
    private val edits = FakeEdits().apply { values["layer_height"] = "0.16" }
    private val opened = OpenedProjects()
    private val runs = CalibrationRuns()

    private fun viewModel(saved: PresetSelection? = selection): CalibrationViewModel {
        val start = StartCalibrationUseCase(engine, PresetPicker(FakeCatalog(), FakeSettings(saved)), edits, opened, runs)
        return CalibrationViewModel(start, FinishCalibrationUseCase(engine, edits, runs, start), runs)
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `without a printer there is nothing to start`() {
        val vm = viewModel(saved = null)
        assertNotNull(vm.state.value.unavailable)
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.TEMPERATURE))
        assertNull(vm.state.value.form)
    }

    @Test
    fun `a form opens with the printer's defaults, and another filament brings its temperatures`() {
        val vm = viewModel()
        assertEquals("Printer", vm.state.value.printerName)
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.TEMPERATURE))
        assertEquals(TemperatureForm(220.0, 190.0), vm.state.value.form)
        vm.onIntent(CalibrationIntent.Update((vm.state.value.form as TemperatureForm).withFilament(1)))
        assertEquals(TemperatureForm(250.0, 220.0, filament = 1), vm.state.value.form)
    }

    @Test
    fun `values the dialog would refuse are explained and nothing is built`() {
        val vm = viewModel()
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.RETRACTION))
        vm.onIntent(CalibrationIntent.Update(RetractionForm(end = 0.0)))
        vm.onIntent(CalibrationIntent.Start)
        assertEquals(R.string.calibration_problem_range_positive, vm.state.value.problem?.message)
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun `a started test is built with the unsaved changes, adds its own, and opens on the plate`() = runTest {
        val vm = viewModel()
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.PRESSURE_ADVANCE))
        vm.onIntent(CalibrationIntent.Start)

        val (request, config) = engine.requests.single()
        assertEquals(CalibrationTest.PA_TOWER, request.test)
        assertEquals(selection, config.presets)
        assertEquals(mapOf("layer_height" to "0.16"), config.overrides)
        assertEquals(mapOf("layer_height" to "0.16", "wipe" to "0"), edits.values)

        val event = assertIs<CalibrationEvent.OpenPlate>(vm.events.first())
        assertEquals(listOf("No speeds provided"), event.notes)
        assertEquals("Pressure Advance Test", opened.take(event.path)?.sourcePath)
        assertNull(vm.state.value.form)
    }

    @Test
    fun `a test the engine can't build says why and keeps the form`() {
        engine.setupResult = Result.failure(IllegalStateException("The calibration model has no objects"))
        val vm = viewModel()
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.VFA))
        vm.onIntent(CalibrationIntent.Start)
        assertEquals("The calibration model has no objects", vm.state.value.error)
        assertIs<VfaForm>(vm.state.value.form)
        assertTrue(edits.values.keys == setOf("layer_height"))
    }

    // --- results ---------------------------------------------------------------

    @Test
    fun `readings become settings as the generator stepped them`() {
        assertEquals(mapOf("filament_max_volumetric_speed" to "17"), MaxFlowrateResult(5.0, 0.5, 24.0).values(emptyMap(), marlin))
        assertEquals(
            mapOf("enable_pressure_advance" to "1", "pressure_advance" to "0.034"),
            PressureAdvanceResult(true, 0.0, 0.002, height = 17.0).values(emptyMap(), marlin),
        )
        assertEquals("0.045", PressureAdvanceResult(false, 0.0, 0.005, value = 0.045).values(emptyMap(), marlin)?.get("pressure_advance"))
        // The retraction tower's base is 0.4 mm, and each whole mm above it is a step.
        assertEquals(mapOf("filament_retraction_length" to "0.8"), RetractionResult(0.0, 0.1, 8.9).values(emptyMap(), marlin))
        assertNull(MaxFlowrateResult(5.0, 0.5).values(emptyMap(), marlin))
    }

    @Test
    fun `a flow patch adds to the ratio for YOLO and scales it for the passes`() {
        val current = mapOf("filament_flow_ratio" to "0.98")
        assertEquals("1", FlowRatioResult(linear = true, modifier = 0.02).values(current, marlin)?.get("filament_flow_ratio"))
        assertEquals("0.931", FlowRatioResult(linear = false, modifier = -5.0).values(current, marlin)?.get("filament_flow_ratio"))
        assertNull(FlowRatioResult(linear = true, modifier = 0.02).values(emptyMap(), marlin))
    }

    @Test
    fun `cornering and input shaping go to the printer's settings`() {
        assertEquals(mapOf("machine_max_jerk_x" to "8", "machine_max_jerk_y" to "8"), CorneringResult(8.0).values(emptyMap(), marlin))
        assertEquals(mapOf("machine_max_junction_deviation" to "0.08"), CorneringResult(0.08).values(emptyMap(), junction))
        assertEquals(
            mapOf("input_shaping_emit" to "1", "input_shaping_freq_x" to "42", "input_shaping_freq_y" to "42", "input_shaping_type" to "MZV"),
            ShapingFrequencyResult(42.0, 55.0, "MZV").values(emptyMap(), reprap),
        )
        assertEquals("0.12", ShapingDampingResult(0.1, 0.12).values(emptyMap(), klipper)?.get("input_shaping_damp_y"))
    }

    @Test
    fun `a result puts the test's settings back and keeps itself as an unsaved change`() = runTest {
        edits.values["wipe"] = "1"
        val vm = viewModel()
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.PRESSURE_ADVANCE))
        vm.onIntent(CalibrationIntent.Start)
        vm.events.first()
        assertEquals("0", edits.values["wipe"])
        assertEquals(RunningTest("Pressure Advance Test", CalibrationKind.PRESSURE_ADVANCE), vm.state.value.running)

        vm.onIntent(CalibrationIntent.OpenResult())
        val form = assertIs<PressureAdvanceResult>(vm.state.value.result)
        assertTrue(form.byHeight)
        vm.onIntent(CalibrationIntent.UpdateResult(form.copy(height = 20.0)))
        vm.onIntent(CalibrationIntent.SaveResult)

        assertIs<CalibrationEvent.ResultKept>(vm.events.first())
        // The test's own change is undone (wipe back to the user's), before the result is worked out.
        assertEquals(mapOf("layer_height" to "0.16", "wipe" to "1"), engine.applied.single().first.overrides)
        assertEquals(mapOf("layer_height" to "0.16", "wipe" to "1", "enable_pressure_advance" to "1", "pressure_advance" to "0.04"), edits.values)
        assertNull(vm.state.value.running)
        assertNull(vm.state.value.result)
    }

    @Test
    fun `putting a test's settings back removes those it added`() = runTest {
        val vm = viewModel()
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.RETRACTION))
        vm.onIntent(CalibrationIntent.Start)
        vm.events.first()
        vm.onIntent(CalibrationIntent.PutBack)
        assertIs<CalibrationEvent.SettingsPutBack>(vm.events.first())
        assertEquals(mapOf("layer_height" to "0.16"), edits.values)
        assertNull(vm.state.value.running)
    }

    @Test
    fun `a flow result reads the filament's ratio and is kept for that filament`() = runTest {
        val vm = viewModel()
        vm.onIntent(CalibrationIntent.Open(CalibrationKind.FLOW_RATIO))
        vm.onIntent(CalibrationIntent.OpenResult(CalibrationKind.FLOW_RATIO))
        val form = assertIs<FlowRatioResult>(vm.state.value.result)
        vm.onIntent(CalibrationIntent.UpdateResult(form.copy(modifier = 0.01, filament = 1)))
        assertEquals(mapOf("filament_flow_ratio" to "0.98"), vm.state.value.current)
        vm.onIntent(CalibrationIntent.SaveResult)
        vm.events.first()
        assertEquals(1, engine.applied.single().second)
        assertEquals("0.98,0.99", edits.values["filament_flow_ratio"])
    }
}
