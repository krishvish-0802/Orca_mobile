package com.orcamobile.feature.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.ChoiceSheet
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.designsystem.component.UnsavedChangesDialog
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.LocalFloatingBarInset
import com.orcamobile.core.designsystem.glass.PillShape
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.icon.OrcaIcons
import com.orcamobile.core.designsystem.theme.OrcaTheme
import com.orcamobile.core.domain.presets.UnsavedChoice
import com.orcamobile.core.domain.printer.ChosenPrinter
import com.orcamobile.core.model.EngineInfo
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PresetKind
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.viewport.PlateViewport
import kotlin.math.abs

@Composable
fun HomeRoute(
    onOpenModel: (path: String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenPrinters: () -> Unit = {},
    onOpenCalibration: () -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    /** An empty plate, to add objects to. */
    onOpenEmptyPlate: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // On start and whenever the app comes back: is there a newer build?
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(HomeIntent.CheckForUpdate)
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenModel -> onOpenModel(event.path)
                HomeEvent.OpenSetup -> onOpenSetup()
            }
        }
    }
    // Any document type: model files have no reliable MIME type.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.onIntent(HomeIntent.ImportModel(it.toString())) }
    }
    HomeScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onPickModel = { picker.launch(arrayOf("*/*")) },
        onOpenEmptyPlate = onOpenEmptyPlate,
        onOpenSettings = onOpenSettings,
        onOpenSetup = onOpenSetup,
        onOpenPrinters = onOpenPrinters,
        onOpenCalibration = onOpenCalibration,
        onOpenDiscover = onOpenDiscover,
    )
}

/** Which preset list a choice sheet is open for. */
private enum class PresetField(val kind: PresetKind?) {
    VENDOR(null),
    PRINTER(PresetKind.PRINTER),
    PROCESS(PresetKind.PROCESS),
    FILAMENT(PresetKind.FILAMENT),
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    onIntent: (HomeIntent) -> Unit,
    onPickModel: () -> Unit,
    onOpenEmptyPlate: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenSetup: () -> Unit = {},
    onOpenPrinters: () -> Unit = {},
    onOpenCalibration: () -> Unit = {},
    onOpenDiscover: () -> Unit = {},
) {
    var choosing by rememberSaveable { mutableStateOf<PresetField?>(null) }
    Scaffold(containerColor = Color.Transparent) { padding ->
        Box(Modifier.fillMaxSize()) {
            // The build area behind it all: a tap on any empty spot, or a swipe up, opens it empty.
            if (state.engine is EngineUiState.Ready) {
                HomePlate(state, onOpenEmptyPlate, Modifier.fillMaxSize())
            }
            // Plain columns, not scrolling ones: their empty spots pass touches on to the plate.
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp + LocalFloatingBarInset.current),
            ) {
                val ready = state.engine is EngineUiState.Ready
                val printerCard: @Composable () -> Unit = {
                    PrinterCard(
                        printer = state.printer,
                        setup = state.printerSetup,
                        onChoose = { choosing = it },
                        onOpenPrinters = onOpenPrinters,
                        onOpenSettings = onOpenSettings,
                        onOpenCalibration = onOpenCalibration,
                    )
                }
                if (maxWidth > maxHeight) {
                    // Landscape: the start on the left, the printer on the right, the plate between.
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Header(state.engine)
                            UpdateCard(state.update, onIntent)
                            if (ready) StartCard(state, onIntent, onPickModel)
                            Spacer(Modifier.weight(1f))
                            if (ready) EmptyPlateHint(Modifier.align(Alignment.CenterHorizontally))
                        }
                        if (ready) {
                            Column(
                                Modifier.widthIn(max = 420.dp).weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                printerCard()
                                TextButton(onClick = onOpenSetup, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                    Text(stringResource(R.string.home_run_setup))
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Header(state.engine)
                        UpdateCard(state.update, onIntent)
                        // The plate shows through here.
                        Spacer(Modifier.weight(1f))
                        if (ready) {
                            EmptyPlateHint(Modifier.align(Alignment.CenterHorizontally))
                            StartCard(state, onIntent, onPickModel)
                            printerCard()
                            TextButton(onClick = onOpenSetup, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                Text(stringResource(R.string.home_run_setup))
                            }
                        }
                    }
                }
            }
        }
    }
    choosing?.let { field ->
        val setup = state.printerSetup
        val (title, options, selected) = when (field) {
            PresetField.VENDOR -> Triple(R.string.home_printer_vendor, setup.vendors, setup.vendor)
            PresetField.PRINTER -> Triple(R.string.home_printer_printer, setup.printers, setup.printer)
            PresetField.PROCESS -> Triple(R.string.home_printer_process, setup.processes, setup.process)
            PresetField.FILAMENT -> Triple(R.string.home_printer_filament, setup.filaments, setup.filament)
        }
        ChoiceSheet(
            title = stringResource(title),
            options = options,
            selected = selected,
            onSelect = { choice ->
                onIntent(
                    when (field) {
                        PresetField.VENDOR -> HomeIntent.SelectVendor(choice)
                        PresetField.PRINTER -> HomeIntent.SelectPrinter(choice)
                        PresetField.PROCESS -> HomeIntent.SelectProcess(choice)
                        PresetField.FILAMENT -> HomeIntent.SelectFilament(choice)
                    },
                )
            },
            onDismiss = { choosing = null },
            searchHint = stringResource(R.string.home_search),
            marked = field.kind?.let(setup::userNames).orEmpty(),
            markLabel = stringResource(R.string.home_preset_yours),
        )
    }
    state.unsaved?.let { prompt ->
        key(prompt) {
            UnsavedChangesDialog(
                changes = prompt.changes,
                from = prompt.from,
                to = prompt.to,
                canSave = true,
                error = prompt.error,
                onKeep = { onIntent(HomeIntent.ResolveUnsaved(UnsavedChoice.Keep)) },
                onDiscard = { onIntent(HomeIntent.ResolveUnsaved(UnsavedChoice.Discard)) },
                onSave = { name -> onIntent(HomeIntent.ResolveUnsaved(UnsavedChoice.Save(name))) },
                onDismiss = { onIntent(HomeIntent.ResolveUnsaved(null)) },
            )
        }
    }
}

@Composable
private fun Header(engine: EngineUiState) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.home_title), style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
        when (engine) {
            EngineUiState.Loading -> Text(stringResource(R.string.home_engine_loading), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            is EngineUiState.Ready -> Text(
                stringResource(R.string.home_engine_ready, engine.info.orcaVersion, engine.info.upstreamCommit),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            is EngineUiState.Unavailable -> Text(
                stringResource(R.string.home_engine_unavailable, engine.reason),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The way in: open a model, or try the sample cube. */
@Composable
private fun StartCard(state: HomeUiState, onIntent: (HomeIntent) -> Unit, onPickModel: () -> Unit) {
    GlassSurface(shape = MaterialTheme.shapes.extraLarge, tint = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.home_open_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            if (state.importing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            state.importError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryPillButton(
                    text = stringResource(R.string.home_open_model),
                    icon = Icons.Filled.Add,
                    onClick = onPickModel,
                    enabled = !state.importing,
                    modifier = Modifier.weight(1f),
                )
                TonalPillButton(
                    text = stringResource(R.string.home_open_sample),
                    onClick = { onIntent(HomeIntent.OpenSample) },
                    enabled = !state.importing,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * The printer, all in one place: the one prints go to and what it's doing
 * (tap for every printer), the presets slices use, and their settings.
 */
@Composable
private fun PrinterCard(
    printer: ChosenPrinter?,
    setup: PrinterSetupUiState,
    onChoose: (PresetField) -> Unit,
    onOpenPrinters: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCalibration: () -> Unit,
) {
    GlassSurface(shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ConnectedPrinterRow(printer, onOpenPrinters)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 4.dp))
            val notChosen = stringResource(R.string.home_not_chosen)
            val tiles = listOf(
                Triple(PresetField.VENDOR, R.string.home_printer_vendor, setup.vendor to setup.vendors.isNotEmpty()),
                Triple(PresetField.PRINTER, R.string.home_printer_printer, setup.printer to setup.printers.isNotEmpty()),
                Triple(PresetField.PROCESS, R.string.home_printer_process, setup.process to setup.processes.isNotEmpty()),
                Triple(PresetField.FILAMENT, R.string.home_printer_filament, setup.filament to setup.filaments.isNotEmpty()),
            )
            // Two by two: vendor and printer, then process and filament.
            for (pair in tiles.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((field, label, value) in pair) {
                        val (selected, available) = value
                        PresetTile(stringResource(label), selected ?: notChosen, available, Modifier.weight(1f)) { onChoose(field) }
                    }
                }
            }
            when {
                setup.loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                setup.error != null -> Text(setup.error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                setup.selection == null -> Text(
                    stringResource(R.string.home_printer_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TonalPillButton(
                    stringResource(R.string.home_print_settings),
                    onClick = onOpenSettings,
                    icon = Icons.Filled.Settings,
                    modifier = Modifier.weight(1f),
                )
                TonalPillButton(
                    stringResource(R.string.home_calibration),
                    onClick = onOpenCalibration,
                    icon = OrcaIcons.Tune,
                    enabled = setup.selection != null,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The printer prints go to and what it's doing; a tap opens every printer. */
@Composable
private fun ConnectedPrinterRow(printer: ChosenPrinter?, onOpenPrinters: () -> Unit) {
    Surface(onClick = onOpenPrinters, shape = MaterialTheme.shapes.large, color = Color.Transparent) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val state = printer?.state
            Box(
                Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (printer == null) Icons.Filled.Add else Icons.Filled.Build, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    printer?.printer?.name ?: stringResource(R.string.home_printer_add),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        printer == null -> stringResource(R.string.home_printer_add_description)
                        state == null -> stringResource(R.string.home_printer_upload_only)
                        else -> printerStatus(state)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state?.machine == MachineState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val progress = state?.job?.progress?.takeIf { state.machine.printing }
                if (progress != null) LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            if (printer != null && printer.count > 1) {
                Text(
                    pluralStringResource(R.plurals.home_printers_count, printer.count, printer.count),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A preset to choose: what it is, and the one chosen. */
@Composable
private fun PresetTile(label: String, value: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    GlassSurface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        blur = false,
        tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.35f),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val MachineState.printing: Boolean
    get() = this == MachineState.PRINTING || this == MachineState.PAUSING || this == MachineState.PAUSED || this == MachineState.PREPARING

/** What the printer is doing, in a line: its state, and how far a print has got. */
@Composable
private fun printerStatus(state: PrinterState): String {
    val base = when (state.link) {
        PrinterLink.Connecting -> return stringResource(R.string.home_printer_connecting)
        is PrinterLink.Offline -> return stringResource(R.string.home_printer_offline)
        PrinterLink.Online -> stringResource(
            when (state.machine) {
                MachineState.UNKNOWN -> R.string.home_printer_online
                MachineState.IDLE -> R.string.home_printer_idle
                MachineState.PREPARING -> R.string.home_printer_preparing
                MachineState.PRINTING -> R.string.home_printer_printing
                MachineState.PAUSING, MachineState.PAUSED -> R.string.home_printer_paused
                MachineState.STOPPING, MachineState.CANCELLED -> R.string.home_printer_stopped
                MachineState.FINISHED -> R.string.home_printer_finished
                MachineState.ERROR -> R.string.home_printer_error
                MachineState.BUSY -> R.string.home_printer_busy
            },
        )
    }
    val job = state.job?.takeIf { state.machine.printing } ?: return base
    val parts = listOfNotNull(
        base,
        job.progress?.let { "${(it * 100).toInt()}%" },
        job.remainingSeconds?.let { stringResource(R.string.home_printer_left, hoursMinutes(it)) },
    )
    return parts.joinToString(" · ")
}

private fun hoursMinutes(seconds: Long): String {
    val minutes = (seconds + 59) / 60
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

@Preview
@Composable
private fun HomeScreenPreview() {
    OrcaTheme {
        HomeScreen(
            state = HomeUiState(
                engine = EngineUiState.Ready(EngineInfo("OrcaSlicer", "2.6.0-dev", "02.08.01.55", "0c62aa085ea9")),
                printerSetup = PrinterSetupUiState(vendors = listOf("Elegoo"), vendor = "Elegoo"),
            ),
            onIntent = {},
            onPickModel = {},
            onOpenSettings = {},
        )
    }
}

/**
 * The chosen printer's plate, still, behind the home screen. A tap on it, or
 * a swipe up from it, opens it as an empty plate to add objects to.
 */
@Composable
private fun HomePlate(state: HomeUiState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val currentOpen by rememberUpdatedState(onOpen)
    val swipe = with(LocalDensity.current) { 64.dp.toPx() }
    Box(modifier) {
        PlateViewport(
            bed = state.bed,
            project = null,
            darkScene = state.darkBuildArea && isSystemInDarkTheme(),
            modifier = Modifier.fillMaxSize(),
        )
        // Over the plate, so the camera stays put: a tap, or a swipe up, opens it.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var moved = Offset.Zero
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            moved = change.position - down.position
                            if (!change.pressed) break
                        }
                        val tapped = moved.getDistance() < viewConfiguration.touchSlop
                        val swipedUp = -moved.y > swipe && abs(moved.y) > abs(moved.x)
                        if (tapped || swipedUp) {
                            haptics.snap()
                            currentOpen()
                        }
                    }
                },
        )
    }
}

/** Says what the plate behind does: tap or swipe up for an empty one. */
@Composable
private fun EmptyPlateHint(modifier: Modifier = Modifier) {
    Row(
        modifier.glass(PillShape, blur = false).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.home_empty_plate_hint), style = MaterialTheme.typography.labelMedium)
    }
}
