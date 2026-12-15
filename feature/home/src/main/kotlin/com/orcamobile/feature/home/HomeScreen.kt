package com.orcamobile.feature.home

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.orcamobile.core.designsystem.component.ChoiceSheet
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.designsystem.component.UnsavedChangesDialog
import com.orcamobile.core.designsystem.glass.GlassSource
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.LocalFloatingBarInset
import com.orcamobile.core.designsystem.glass.LocalGlassBackdrop
import com.orcamobile.core.designsystem.glass.ProgressiveFrost
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.glass.glassSource
import com.orcamobile.core.designsystem.glass.rememberGlassSource
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.layout.PlateSplit
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.core.designsystem.theme.OrcaTheme
import com.orcamobile.core.designsystem.theme.rise
import com.orcamobile.core.domain.presets.UnsavedChoice
import com.orcamobile.core.domain.printer.ChosenPrinter
import com.orcamobile.core.model.EngineInfo
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PresetKind
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterReach
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.viewport.PlateViewport
import kotlinx.coroutines.delay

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
    onOpenAbout: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // On start, whenever the app comes back, and every little while as Home stays open: is there a
    // newer build? (The view model spaces the checks out.)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.onIntent(HomeIntent.CheckForUpdate)
                delay(UPDATE_POLL_MILLIS)
            }
        }
    }
    // The showcase behind: a new model each round, only while Home is on screen.
    val hasBed = state.bed != null
    LaunchedEffect(viewModel, lifecycle, hasBed) {
        if (!hasBed) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    viewModel.onIntent(HomeIntent.NextShowcase)
                    delay(SHOWCASE_ROUND_MILLIS)
                }
            } finally {
                // Gone from the plate while Home is away: back, it starts afresh with the next model
                // (not the last one's first layers flashing up first).
                viewModel.onIntent(HomeIntent.StopShowcase)
            }
        }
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
        onOpenAbout = onOpenAbout,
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
    onOpenAbout: () -> Unit = {},
) {
    var choosing by rememberSaveable { mutableStateOf<PresetField?>(null) }
    // The glass here sees the plate's frost (the plate itself, a GL surface, can't be seen through).
    val plateGlass = rememberGlassSource()
    CompositionLocalProvider(LocalGlassBackdrop provides plateGlass) {
    Scaffold(containerColor = Color.Transparent) { padding ->
        val ready = state.engine is EngineUiState.Ready
        // Where the options start (their top, or their left on a phone on its side): the plate is
        // clear above (or left of) it, frosted gradually below.
        var edge by remember { mutableFloatStateOf(Float.NaN) }
        val haptics = rememberHaptics()
        val density = LocalDensity.current
        val currentOpen by rememberUpdatedState(onOpenEmptyPlate)
        // Pulling the options down opens the plate: past [PULL_TO_OPEN] (or flung), on letting go.
        var pull by remember { mutableFloatStateOf(0f) }
        var armed by remember { mutableStateOf(false) }
        val openAt = with(density) { PULL_TO_OPEN.toPx() }
        val pullState = rememberDraggableState { delta ->
            pull = (pull + delta * PULL_RESISTANCE).coerceAtLeast(0f)
            val past = pull >= openAt
            if (past != armed) {
                armed = past
                if (past) haptics.detent(true) else haptics.tick()
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Shared as everywhere (PlateSplit): the plate above (or at the right), the options below (or at the left).
            val wide = PlateSplit.wide(maxWidth, maxHeight)
            if (ready) HomePlate(state, onOpenEmptyPlate, edge, wide, plateGlass, Modifier.fillMaxSize())
            val options: @Composable ColumnScope.() -> Unit = {
                UpdateCard(state.update, onIntent)
                if (ready) {
                    // Arriving one after another, from the hint down.
                    EmptyPlateHint(wide, Modifier.align(Alignment.CenterHorizontally).rise(0))
                    Box(Modifier.rise(1)) { StartRow(state, onIntent, onPickModel) }
                    Box(Modifier.rise(2)) {
                        PrinterCard(
                            printer = state.printer,
                            setup = state.printerSetup,
                            onChoose = { choosing = it },
                            onOpenPrinters = onOpenPrinters,
                            onOpenSettings = onOpenSettings,
                            onOpenCalibration = onOpenCalibration,
                            onOpenSetup = onOpenSetup,
                        )
                    }
                    // What it is and its licences, small, under everything.
                    TextButton(
                        onClick = onOpenAbout,
                        modifier = Modifier.align(Alignment.CenterHorizontally).height(32.dp).rise(3),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text(
                            stringResource(R.string.home_about),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Header(state.engine)
                }
            }
            val inset = Modifier
                .padding(padding)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp + LocalFloatingBarInset.current)
            if (wide) {
                // On its side: the options at the left, the plate clear at the right.
                Column(
                    Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .fillMaxWidth(1f - PlateSplit.WIDE)
                        .onGloballyPositioned { edge = it.boundsInRoot().right }
                        .verticalScroll(rememberScrollState())
                        .then(inset),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                    content = options,
                )
            } else {
                // Upright: the options in the lower half, the plate clear above. They follow a pull
                // down (the edge stays put: it's measured outside the move).
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onGloballyPositioned { edge = it.boundsInRoot().top }
                        .draggable(
                            pullState,
                            Orientation.Vertical,
                            enabled = ready,
                            onDragStopped = { velocity ->
                                if (armed || velocity > FLING_TO_OPEN) {
                                    haptics.snap()
                                    currentOpen()
                                }
                                armed = false
                                animate(pull, 0f, animationSpec = OrcaMotion.bouncy()) { value, _ -> pull = value }
                            },
                        )
                        .graphicsLayer {
                            translationY = pull
                            alpha = 1f - (pull / (openAt * 2f)).coerceIn(0f, 0.6f)
                        }
                        .then(inset),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = options,
                )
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
private fun StartRow(state: HomeUiState, onIntent: (HomeIntent) -> Unit, onPickModel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.importing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        state.importError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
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
    onOpenSetup: () -> Unit,
) {
    // Light glass, tint only: it stands on the plate's frost already.
    GlassSurface(shape = MaterialTheme.shapes.extraLarge, blur = false, tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.3f)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ConnectedPrinterRow(printer, onOpenPrinters)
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
                TonalPillButton(stringResource(R.string.home_settings_short), onClick = onOpenSettings, modifier = Modifier.weight(1f))
                TonalPillButton(
                    stringResource(R.string.home_calibrate),
                    onClick = onOpenCalibration,
                    enabled = setup.selection != null,
                    modifier = Modifier.weight(1f),
                )
                TonalPillButton(stringResource(R.string.home_setup), onClick = onOpenSetup, modifier = Modifier.weight(1f))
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
                    .background(MaterialTheme.colorScheme.primaryContainer, OctagonShape),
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
                        else -> printerStatus(state, printer.reach)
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
private fun printerStatus(state: PrinterState, reach: PrinterReach): String {
    if (reach == PrinterReach.AWAY && state.link != PrinterLink.Online) return stringResource(R.string.home_printer_away)
    val status = printerStatus(state)
    return if (reach == PrinterReach.REMOTE) stringResource(R.string.home_printer_remote, status) else status
}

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
 * The chosen printer's plate, still, behind the home screen, centred in its
 * part of the screen (PlateSplit): clear there, frosted by degrees towards
 * the options ([edge]: where they start, in the screen's pixels; at their
 * right when [wide]). A tap on the clear part opens the plate empty.
 */
@Composable
private fun HomePlate(
    state: HomeUiState,
    onOpen: () -> Unit,
    edge: Float,
    wide: Boolean,
    glass: GlassSource,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val currentOpen by rememberUpdatedState(onOpen)
    val density = LocalDensity.current
    val dark = state.darkBuildArea && isSystemInDarkTheme()
    val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
    val barInset = with(density) { LocalFloatingBarInset.current.toPx() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        val focus = if (wide) {
            Rect(width * (1f - PlateSplit.WIDE), statusBar, width, height - barInset)
        } else {
            Rect(0f, statusBar, width, height * PlateSplit.UPRIGHT)
        }
        // A picture of the plate for the frost, once it has drawn (framed anew for a new focus),
        // and once each showcase model has printed (only then: a picture redraws all the glass on it).
        var request by remember { mutableIntStateOf(0) }
        var still by remember { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(state.bed, dark, focus) {
            delay(PLATE_SETTLE_MILLIS)
            request++
        }
        val round = state.showcase?.round
        LaunchedEffect(round) {
            if (round == null) return@LaunchedEffect
            delay(SHOWCASE_PRINTED_MILLIS)
            request++
        }
        PlateViewport(
            bed = state.bed,
            project = state.showcase?.project,
            showcase = state.showcase?.round,
            filamentColours = listOfNotNull(state.showcase?.let { Color(it.colour) }),
            darkScene = dark,
            focus = focus,
            snapshotRequest = request,
            // Small: the frost softens and stretches it.
            snapshotScale = FROST_PICTURE_SCALE,
            onSnapshot = { still = it },
            modifier = Modifier.fillMaxSize(),
        )
        if (!edge.isNaN()) {
            val lead = with(density) { FROST_LEAD.toPx() }
            // Where the options start, here; the frost meets them no further in than the split.
            val local = if (wide) maxOf(edge - origin.x, focus.left) else minOf(edge - origin.y, focus.bottom)
            ProgressiveFrost(
                still = still,
                clearUntil = if (wide) local + lead else local - lead,
                feather = FROST_FEATHER,
                across = wide,
                reverse = wide,
                modifier = Modifier.fillMaxSize().glassSource(glass),
            )
            // Over the clear part only, so the camera stays put: a tap opens it.
            val clear = with(density) { (if (wide) width - local else local).coerceAtLeast(0f).toDp() }
            Box(
                (if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(clear) else Modifier.fillMaxWidth().height(clear))
                    .pointerInput(Unit) {
                        detectTapGestures {
                            haptics.snap()
                            currentOpen()
                        }
                    },
            )
        }
    }
}

/** A showcase round: printing (6.5 s), standing, fading (by 9.8 s), then the next. */
private const val SHOWCASE_ROUND_MILLIS = 10_000L

/** When into a showcase round its model has printed, and the frost under the options is pictured anew. */
private const val SHOWCASE_PRINTED_MILLIS = 7_000L

/** How often Home asks for a newer build while it's open. */
private const val UPDATE_POLL_MILLIS = 2 * 60 * 1000L

/** How long after the plate is shown it's pictured for its frost (it has drawn by then). */
private const val PLATE_SETTLE_MILLIS = 400L

/** How far before the options the frost starts to come on, and over how much it comes fully on. */
private val FROST_LEAD = 72.dp
private val FROST_FEATHER = 128.dp

/** How far the options are pulled down to open the plate, how much they give, and a fling that opens it too. */
private val PULL_TO_OPEN = 88.dp
private const val PULL_RESISTANCE = 0.6f
private const val FLING_TO_OPEN = 1800f

/**
 * Says what the plate behind does without words: a glowing chevron pair that
 * slides down now and then (pull the options down, or tap the plate); on its
 * side, pointing right, at the plate.
 */
@Composable
private fun EmptyPlateHint(wide: Boolean, modifier: Modifier = Modifier) {
    val glow = MaterialTheme.colorScheme.primary
    val label = stringResource(if (wide) R.string.home_empty_plate_hint_wide else R.string.home_empty_plate_hint)
    val motion = rememberInfiniteTransition(label = "hint")
    // A slide and back, then a rest: still between beats, so it draws nothing then.
    val beat by motion.animateFloat(
        initialValue = 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = HINT_BEAT_MILLIS
                0f at 0
                1f at 520 using FastOutSlowInEasing
                0f at 1100 using FastOutSlowInEasing
                0f at HINT_BEAT_MILLIS
            },
        ),
        label = "beat",
    )
    Canvas(
        modifier
            .size(width = 56.dp, height = 44.dp)
            .semantics { contentDescription = label },
    ) {
        val travel = 8.dp.toPx() * beat
        rotate(if (wide) -90f else 0f) {
            for (step in 0..1) {
                // Two chevrons, the lower one brighter, both travelling the way to go.
                val y = size.height * (0.32f + 0.3f * step) + travel
                val half = size.width * 0.32f
                val drop = size.height * 0.16f
                val path = Path().apply {
                    moveTo(center.x - half, y - drop)
                    lineTo(center.x, y + drop)
                    lineTo(center.x + half, y - drop)
                }
                val strength = (if (step == 0) 0.45f else 0.95f) * (0.75f + 0.25f * beat)
                // The glow: wider, fainter strokes under the line.
                for ((width, alpha) in listOf(12.dp to 0.08f, 8.dp to 0.14f, 5.dp to 0.22f)) {
                    drawPath(path, glow.copy(alpha = alpha * strength), style = Stroke(width.toPx(), cap = StrokeCap.Butt, join = StrokeJoin.Miter))
                }
                drawPath(path, glow.copy(alpha = strength), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Butt, join = StrokeJoin.Miter))
            }
        }
    }
}

/** One beat of the hint: its slide and back, then a rest. */
private const val HINT_BEAT_MILLIS = 2400

/** The size of the plate's picture for the frost, of the view's. */
private const val FROST_PICTURE_SCALE = 0.1f
