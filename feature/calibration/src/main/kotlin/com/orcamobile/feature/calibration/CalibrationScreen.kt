package com.orcamobile.feature.calibration

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.DropdownField
import com.orcamobile.core.designsystem.component.FitColumn
import com.orcamobile.core.designsystem.component.NumberField
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.SectionHeader
import com.orcamobile.core.designsystem.component.Switch
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.designsystem.icon.OrcaIcons
import com.orcamobile.core.designsystem.theme.rise
import com.orcamobile.core.model.CalibrationPrinter
import kotlinx.coroutines.launch
import java.util.Locale

/** The desktop's Calibration guide (its Calibration menu links the same page). */
private const val GUIDE_URL = "https://www.orcaslicer.com/wiki/calibration_guide"

/** The menu's first five tests, then its advanced ones, as the desktop groups them. */
private val TESTS = CalibrationKind.entries.take(5)
private val ADVANCED = CalibrationKind.entries.drop(5)

@Composable
fun CalibrationRoute(
    onBack: () -> Unit,
    onOpenPlate: (path: String) -> Unit,
    onSavePresets: () -> Unit = {},
    viewModel: CalibrationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val kept = stringResource(R.string.calibration_result_kept)
    val savePreset = stringResource(R.string.calibration_result_save_preset)
    val putBack = stringResource(R.string.calibration_put_back_done)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is CalibrationEvent.OpenPlate -> {
                    if (event.notes.isNotEmpty()) Toast.makeText(context, event.notes.joinToString("\n"), Toast.LENGTH_LONG).show()
                    onOpenPlate(event.path)
                }
                CalibrationEvent.ResultKept -> launch {
                    val answer = snackbar.showSnackbar(kept, actionLabel = savePreset, duration = SnackbarDuration.Long)
                    if (answer == SnackbarResult.ActionPerformed) onSavePresets()
                }
                CalibrationEvent.SettingsPutBack -> launch { snackbar.showSnackbar(putBack) }
            }
        }
    }
    CalibrationScreen(state, viewModel::onIntent, onBack, snackbar)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationScreen(
    state: CalibrationUiState,
    onIntent: (CalibrationIntent) -> Unit,
    onBack: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    val uri = LocalUriHandler.current
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            GlassTopBar(
                title = { Text(stringResource(R.string.calibration_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.calibration_back))
                    }
                },
            )
        },
    ) { padding ->
        // Every test on one screen, as tiles two to a row.
        FitColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                stringResource(R.string.calibration_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            state.printerName?.let {
                Text(
                    stringResource(R.string.calibration_printing_with, it),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
            state.running?.let { RunningCard(it, onIntent) }
            when {
                state.loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                state.unavailable != null -> {
                    Text(state.unavailable, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { onIntent(CalibrationIntent.Retry) }) { Text(stringResource(R.string.calibration_retry)) }
                }
                else -> {
                    TestGroup(R.string.calibration_section_tests, TESTS, onIntent)
                    TestGroup(R.string.calibration_section_advanced, ADVANCED, onIntent)
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { uri.openUri(GUIDE_URL) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.calibration_guide), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    val form = state.form
    val printer = state.printer
    val result = state.result
    if (result != null && printer != null) {
        ModalBottomSheet(
            onDismissRequest = { onIntent(CalibrationIntent.CloseResult) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            ResultSheet(state, result, printer, onIntent)
        }
    }
    if (form != null && printer != null) {
        ModalBottomSheet(
            onDismissRequest = { onIntent(CalibrationIntent.Close) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            FormSheet(state, form, printer, onIntent)
        }
    }
}

@Composable
private fun TestGroup(title: Int, kinds: List<CalibrationKind>, onIntent: (CalibrationIntent) -> Unit) {
    SectionHeader(stringResource(title))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Two to a row on a phone held upright, four when it's on its side (or on a tablet).
        val perRow = if (LocalConfiguration.current.screenWidthDp >= 600) 4 else 2
        for ((line, row) in kinds.chunked(perRow).withIndex()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
                // Rising in one after another, row by row.
                for ((place, kind) in row.withIndex()) {
                    TestTile(kind, Modifier.weight(1f).fillMaxHeight().rise(line * perRow + place)) { onIntent(CalibrationIntent.Open(kind)) }
                }
                // A short last row keeps its tiles the width of the others.
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TestTile(kind: CalibrationKind, modifier: Modifier = Modifier, onClick: () -> Unit) {
    GlassSurface(onClick = onClick, shape = MaterialTheme.shapes.extraLarge, modifier = modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(OrcaIcons.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(stringResource(kind.title), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                stringResource(kind.description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FormSheet(state: CalibrationUiState, form: CalibrationForm, printer: CalibrationPrinter, onIntent: (CalibrationIntent) -> Unit) {
    val update: (CalibrationForm) -> Unit = { onIntent(CalibrationIntent.Update(it)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(form.kind.title), style = MaterialTheme.typography.titleLarge)
        if (state.filaments.size > 1) {
            val labels = state.filaments.mapIndexed { i, name -> stringResource(R.string.calibration_filament_n, i + 1, name) }
            DropdownField(
                label = stringResource(R.string.calibration_filament),
                options = labels,
                selected = labels.getOrNull(form.filament),
                onSelect = { label -> update(form.withFilament(labels.indexOf(label).coerceAtLeast(0))) },
            )
        }
        when (form) {
            is TemperatureForm -> TemperatureFields(form, update)
            is MaxFlowrateForm -> RangeFields(form.start, form.end, form.step, R.string.calibration_unit_flow, 1) { s, e, st ->
                update(form.copy(start = s, end = e, step = st))
            }
            is PressureAdvanceForm -> PressureAdvanceFields(form, update)
            is FlowRatioForm -> FlowRatioFields(form, update)
            is RetractionForm -> RangeFields(form.start, form.end, form.step, R.string.calibration_unit_mm, 2) { s, e, st ->
                update(form.copy(start = s, end = e, step = st))
            }
            is CorneringForm -> CorneringFields(form, printer, update)
            is ShapingFrequencyForm -> ShapingFrequencyFields(form, printer, update)
            is ShapingDampingForm -> ShapingDampingFields(form, printer, update)
            is VfaForm -> {
                RangeFields(form.start, form.end, form.step, R.string.calibration_unit_speed, 0) { s, e, st ->
                    update(form.copy(start = s, end = e, step = st))
                }
                ResizeSwitch(form.resize) { update(form.copy(resize = it)) }
                SwitchRow(R.string.calibration_auto_adjust, form.autoAdjust, enabled = form.resize) { update(form.copy(autoAdjust = it)) }
                Hint(R.string.calibration_auto_adjust_hint)
            }
        }
        state.problem?.let { problem ->
            Text(stringResource(problem.message, *problem.args.toTypedArray()), color = MaterialTheme.colorScheme.error)
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.starting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        PrimaryPillButton(
            text = stringResource(R.string.calibration_create),
            onClick = { onIntent(CalibrationIntent.Start) },
            enabled = !state.starting,
            modifier = Modifier.fillMaxWidth(),
        )
        if (form.kind != CalibrationKind.VFA) {
            TextButton(onClick = { onIntent(CalibrationIntent.OpenResult(form.kind)) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.calibration_printed_already))
            }
        }
    }
}

@Composable
private fun RunningCard(running: RunningTest, onIntent: (CalibrationIntent) -> Unit) {
    GlassSurface(tint = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.calibration_running, running.name), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.calibration_running_hint), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (running.kind != CalibrationKind.VFA) {
                    TonalPillButton(stringResource(R.string.calibration_save_result), onClick = { onIntent(CalibrationIntent.OpenResult()) })
                }
                TextButton(onClick = { onIntent(CalibrationIntent.PutBack) }) { Text(stringResource(R.string.calibration_put_back)) }
            }
        }
    }
}

@Composable
private fun ResultSheet(state: CalibrationUiState, result: ResultForm, printer: CalibrationPrinter, onIntent: (CalibrationIntent) -> Unit) {
    val update: (ResultForm) -> Unit = { onIntent(CalibrationIntent.UpdateResult(it)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.calibration_result_title, stringResource(result.kind.title)), style = MaterialTheme.typography.titleLarge)
        when (result) {
            is TemperatureResult -> NumberField(
                result.temperature, { update(result.copy(temperature = it)) }, stringResource(R.string.calibration_result_best_temperature),
                Modifier.fillMaxWidth(), stringResource(R.string.calibration_unit_celsius), 0,
            )
            is MaxFlowrateResult -> HeightField(result.height, R.string.calibration_result_height_flowrate_hint, result.step, result.start) {
                update(result.copy(height = it))
            }
            is PressureAdvanceResult -> if (result.byHeight) {
                HeightField(result.height, R.string.calibration_result_height_pa_hint, result.step, result.start) { update(result.copy(height = it)) }
            } else {
                NumberField(result.value, { update(result.copy(value = it)) }, stringResource(R.string.calibration_result_value), Modifier.fillMaxWidth(), decimals = 4)
            }
            is FlowRatioResult -> {
                NumberField(
                    result.modifier, { update(result.copy(modifier = it)) }, stringResource(R.string.calibration_result_modifier),
                    Modifier.fillMaxWidth(), decimals = if (result.linear) 3 else 0,
                )
                Hint(if (result.linear) R.string.calibration_result_modifier_yolo_hint else R.string.calibration_result_modifier_pass_hint)
            }
            is RetractionResult -> HeightField(result.height, R.string.calibration_result_height_retraction_hint, result.step, result.start) {
                update(result.copy(height = it))
            }
            is CorneringResult -> NumberField(
                result.value, { update(result.copy(value = it)) }, stringResource(R.string.calibration_result_cornering), Modifier.fillMaxWidth(),
                stringResource(if (printer.junctionDeviation) R.string.calibration_unit_mm else R.string.calibration_unit_speed), 3,
            )
            is ShapingFrequencyResult -> AxisFields(result.x, result.y, printer, R.string.calibration_result_frequency, 0, stringResource(R.string.calibration_unit_hz)) { x, y ->
                update(result.copy(x = x, y = y))
            }
            is ShapingDampingResult -> AxisFields(result.x, result.y, printer, R.string.calibration_result_damping, 3, null) { x, y ->
                update(result.copy(x = x, y = y))
            }
        }
        val lines = result.lines(state.current, printer)
        if (lines.isNotEmpty()) {
            Text(stringResource(R.string.calibration_result_becomes), style = MaterialTheme.typography.labelLarge)
            lines.forEach { line ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(line.label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(line.value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.saving) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        PrimaryPillButton(
            text = stringResource(R.string.calibration_result_keep),
            onClick = { onIntent(CalibrationIntent.SaveResult) },
            enabled = !state.saving && result.values(state.current, printer) != null,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun HeightField(height: Double, hint: Int, step: Double, start: Double, onChange: (Double) -> Unit) {
    NumberField(height, onChange, stringResource(R.string.calibration_result_height), Modifier.fillMaxWidth(), stringResource(R.string.calibration_unit_mm), 1)
    Text(
        stringResource(hint, number(step, 4), number(start, 4)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One value per axis, or one for both where the firmware shapes them as one. */
@Composable
private fun AxisFields(x: Double, y: Double, printer: CalibrationPrinter, label: Int, decimals: Int, unit: String?, onChange: (Double, Double) -> Unit) {
    if (printer.oneFrequencyRange) {
        NumberField(x, { onChange(it, it) }, stringResource(label), Modifier.fillMaxWidth(), unit, decimals)
    } else {
        TwoFields(
            { NumberField(x, { onChange(it, y) }, "${stringResource(label)} X", it, unit, decimals) },
            { NumberField(y, { onChange(x, it) }, "${stringResource(label)} Y", it, unit, decimals) },
        )
    }
}

@Composable
private fun TemperatureFields(form: TemperatureForm, update: (CalibrationForm) -> Unit) {
    val unit = stringResource(R.string.calibration_unit_celsius)
    TwoFields(
        { NumberField(form.start, { update(form.copy(start = it)) }, stringResource(R.string.calibration_start_temperature), it, unit, 0) },
        { NumberField(form.end, { update(form.copy(end = it)) }, stringResource(R.string.calibration_end_temperature), it, unit, 0) },
    )
    Hint(R.string.calibration_temperature_hint)
    ResizeSwitch(form.resize) { update(form.copy(resize = it)) }
}

@Composable
private fun PressureAdvanceFields(form: PressureAdvanceForm, update: (CalibrationForm) -> Unit) {
    Choice(R.string.calibration_extruder, listOf(false, true), form.bowden, { if (it) R.string.calibration_extruder_bowden else R.string.calibration_extruder_direct }) {
        update(form.with(bowden = it))
    }
    Choice(R.string.calibration_method, PaMethod.entries, form.method, { it.label }) { update(form.with(method = it)) }
    NumberField(form.start, { update(form.copy(start = it)) }, stringResource(R.string.calibration_start_pa), Modifier.fillMaxWidth(), decimals = 3)
    TwoFields(
        { NumberField(form.end, { update(form.copy(end = it)) }, stringResource(R.string.calibration_end_pa), it, decimals = 3) },
        { NumberField(form.step, { update(form.copy(step = it)) }, stringResource(R.string.calibration_pa_step), it, decimals = 3) },
    )
    SwitchRow(R.string.calibration_print_numbers, form.printNumbers, enabled = form.numbersChoosable) { update(form.copy(printNumbers = it)) }
    if (form.method == PaMethod.PATTERN) {
        ListField(form.accelerations, R.string.calibration_accelerations) { update(form.copy(accelerations = it)) }
        ListField(form.speeds, R.string.calibration_speeds) { update(form.copy(speeds = it)) }
        Hint(R.string.calibration_values_hint)
    }
}

@Composable
private fun FlowRatioFields(form: FlowRatioForm, update: (CalibrationForm) -> Unit) {
    Choice(R.string.calibration_flow_type, FlowType.entries, form.type, { it.label }) { update(form.copy(type = it)) }
    Choice(R.string.calibration_top_pattern, TopPattern.entries, form.pattern, { it.label }) { update(form.copy(pattern = it)) }
}

@Composable
private fun CorneringFields(form: CorneringForm, printer: CalibrationPrinter, update: (CalibrationForm) -> Unit) {
    Choice(R.string.calibration_test_model, TowerModel.entries, form.model, { it.label }) { update(form.copy(model = it)) }
    val unit = stringResource(if (printer.junctionDeviation) R.string.calibration_unit_mm else R.string.calibration_unit_speed)
    TwoFields(
        { NumberField(form.start, { update(form.copy(start = it)) }, stringResource(R.string.calibration_start), it, unit, 3) },
        { NumberField(form.end, { update(form.copy(end = it)) }, stringResource(R.string.calibration_end), it, unit, 3) },
    )
    form.highValues(printer)?.let { threshold ->
        Text(stringResource(R.string.calibration_cornering_high, String.format(Locale.ROOT, "%.3f", threshold)), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ShapingFrequencyFields(form: ShapingFrequencyForm, printer: CalibrationPrinter, update: (CalibrationForm) -> Unit) {
    Choice(R.string.calibration_test_model, TowerModel.entries.take(2), form.model, { it.label }) { update(form.copy(model = it)) }
    ShaperChoice(printer, form.shaperType) { update(form.copy(shaperType = it)) }
    val hz = stringResource(R.string.calibration_unit_hz)
    val one = printer.oneFrequencyRange
    TwoFields(
        { NumberField(form.startX, { update(form.copy(startX = it)) }, stringResource(if (one) R.string.calibration_frequency_start else R.string.calibration_frequency_x_start), it, hz, 0) },
        { NumberField(form.endX, { update(form.copy(endX = it)) }, stringResource(if (one) R.string.calibration_frequency_end else R.string.calibration_frequency_x_end), it, hz, 0) },
    )
    if (!one) {
        TwoFields(
            { NumberField(form.startY, { update(form.copy(startY = it)) }, stringResource(R.string.calibration_frequency_y_start), it, hz, 0) },
            { NumberField(form.endY, { update(form.copy(endY = it)) }, stringResource(R.string.calibration_frequency_y_end), it, hz, 0) },
        )
    }
    NumberField(form.damping, { update(form.copy(damping = it)) }, stringResource(R.string.calibration_damping), Modifier.fillMaxWidth(), decimals = 3)
}

@Composable
private fun ShapingDampingFields(form: ShapingDampingForm, printer: CalibrationPrinter, update: (CalibrationForm) -> Unit) {
    Choice(R.string.calibration_test_model, TowerModel.entries.take(2), form.model, { it.label }) { update(form.copy(model = it)) }
    ShaperChoice(printer, form.shaperType) { update(form.copy(shaperType = it)) }
    val hz = stringResource(R.string.calibration_unit_hz)
    if (printer.oneFrequencyRange) {
        NumberField(form.frequencyX, { update(form.copy(frequencyX = it)) }, stringResource(R.string.calibration_frequency), Modifier.fillMaxWidth(), hz, 0)
    } else {
        TwoFields(
            { NumberField(form.frequencyX, { update(form.copy(frequencyX = it)) }, stringResource(R.string.calibration_frequency_x), it, hz, 0) },
            { NumberField(form.frequencyY, { update(form.copy(frequencyY = it)) }, stringResource(R.string.calibration_frequency_y), it, hz, 0) },
        )
    }
    TwoFields(
        { NumberField(form.start, { update(form.copy(start = it)) }, stringResource(R.string.calibration_damping_start), it, decimals = 3) },
        { NumberField(form.end, { update(form.copy(end = it)) }, stringResource(R.string.calibration_damping_end), it, decimals = 3) },
    )
}

@Composable
private fun ShaperChoice(printer: CalibrationPrinter, chosen: String?, onChoose: (String) -> Unit) {
    if (printer.shaperTypes.size < 2) return
    DropdownField(
        label = stringResource(R.string.calibration_shaper_type),
        options = printer.shaperTypes,
        selected = chosen ?: printer.shaperTypes.first(),
        onSelect = onChoose,
    )
}

/** Start, end and step of a test's range, in [unit]. */
@Composable
private fun RangeFields(start: Double, end: Double, step: Double, unit: Int, decimals: Int, onChange: (Double, Double, Double) -> Unit) {
    val suffix = stringResource(unit)
    TwoFields(
        { NumberField(start, { onChange(it, end, step) }, stringResource(R.string.calibration_start), it, suffix, decimals) },
        { NumberField(end, { onChange(start, it, step) }, stringResource(R.string.calibration_end), it, suffix, decimals) },
    )
    NumberField(step, { onChange(start, end, it) }, stringResource(R.string.calibration_step), Modifier.fillMaxWidth(), suffix, maxOf(decimals, 1))
}

/** Two fields side by side, each given its share of the row. */
@Composable
private fun TwoFields(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}

@Composable
private fun <T> Choice(label: Int, options: List<T>, selected: T, name: (T) -> Int, onSelect: (T) -> Unit) {
    val names = options.map { stringResource(name(it)) }
    DropdownField(
        label = stringResource(label),
        options = names,
        selected = names[options.indexOf(selected).coerceAtLeast(0)],
        onSelect = { picked -> options.getOrNull(names.indexOf(picked))?.let(onSelect) },
    )
}

@Composable
private fun ListField(value: String, label: Int, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ResizeSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(R.string.calibration_resize, checked, onChange = onChange)
    Hint(R.string.calibration_resize_hint)
}

@Composable
private fun SwitchRow(label: Int, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Hint(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
