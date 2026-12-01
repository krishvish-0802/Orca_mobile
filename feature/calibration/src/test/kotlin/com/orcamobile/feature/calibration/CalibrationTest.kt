package com.orcamobile.feature.calibration

import com.orcamobile.core.domain.calibration.CalibrationEngine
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

        override suspend fun printer(config: PlateConfig, filament: Int) =
            Result.success(klipper.copy(temperatureStart = if (filament == 1) 250 else 220, temperatureEnd = if (filament == 1) 220 else 190))
    }

    private val engine = FakeEngine()
    private val edits = FakeEdits().apply { values["layer_height"] = "0.16" }
    private val opened = OpenedProjects()

    private fun viewModel(saved: PresetSelection? = selection) = CalibrationViewModel(
        StartCalibrationUseCase(engine, PresetPicker(FakeCatalog(), FakeSettings(saved)), edits, opened),
    )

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
}
