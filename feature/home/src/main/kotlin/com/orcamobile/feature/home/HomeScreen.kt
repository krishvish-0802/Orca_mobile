package com.orcamobile.feature.home

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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
import com.orcamobile.core.designsystem.glass.ProgressiveFrost
import com.orcamobile.core.designsystem.glass.bleed
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.core.designsystem.theme.OrcaTheme
import com.orcamobile.core.domain.presets.UnsavedChoice
import com.orcamobile.core.domain.printer.ChosenPrinter
import com.orcamobile.core.model.EngineInfo
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PresetKind
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.viewport.PlateViewport
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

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
            val wide = maxWidth > maxHeight
            if (ready) HomePlate(state, onOpenEmptyPlate, edge, wide, Modifier.fillMaxSize())
            val options: @Composable ColumnScope.() -> Unit = {
                UpdateCard(state.update, onIntent)
                if (ready) {
                    EmptyPlateHint(Modifier.align(Alignment.CenterHorizontally))
                    StartRow(state, onIntent, onPickModel)
                    PrinterCard(
                        printer = state.printer,
                        setup = state.printerSetup,
                        onChoose = { choosing = it },
                        onOpenPrinters = onOpenPrinters,
                        onOpenSettings = onOpenSettings,
                        onOpenCalibration = onOpenCalibration,
                        onOpenSetup = onOpenSetup,
                    )
                } else {
                    Header(state.engine)
                }
            }
            val inset = Modifier
                .padding(padding)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp + LocalFloatingBarInset.current)
            if (wide) {
                // On its side: the options on the right half, the plate clear on the left.
                Column(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(0.5f)
                        .onGloballyPositioned { edge = it.boundsInRoot().left }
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
 * The chosen printer's plate, still, behind the home screen: clear where the
 * options aren't, frosted by degrees towards them ([edge]: where they start,
 * in the screen's pixels; across when [wide]). A tap on the clear part, or a
 * swipe down over it, opens the plate empty to add objects to.
 */
@Composable
private fun HomePlate(state: HomeUiState, onOpen: () -> Unit, edge: Float, wide: Boolean, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val currentOpen by rememberUpdatedState(onOpen)
    val density = LocalDensity.current
    val dark = state.darkBuildArea && isSystemInDarkTheme()
    val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        // Laid out once the options are, so the view is made at its size once.
        if (edge.isNaN()) return@BoxWithConstraints
        val local = if (wide) edge - origin.x else edge - origin.y
        val length = with(density) { if (wide) maxWidth.toPx() else maxHeight.toPx() }
        // The plate is centred in the view, so the view reaches past the top (or the left) far enough
        // that its centre is the clear part's: between the status bar and the options.
        val near = if (wide) 0f else statusBar
        val reach = (length - near - local).coerceAtLeast(0f).roundToInt()
        val reachDp = with(density) { reach.toDp() }
        key(reach, wide) {
            // A picture of the plate for the frost, once it has drawn.
            var request by remember { mutableIntStateOf(0) }
            var still by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(state.bed, dark) {
                delay(PLATE_SETTLE_MILLIS)
                request++
            }
            Box(Modifier.fillMaxSize().bleed(top = if (wide) 0.dp else reachDp, start = if (wide) reachDp else 0.dp)) {
                PlateViewport(
                    bed = state.bed,
                    project = null,
                    darkScene = dark,
                    snapshotRequest = request,
                    snapshotScale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.5f else 0.06f,
                    onSnapshot = { still = it },
                    modifier = Modifier.fillMaxSize(),
                )
                ProgressiveFrost(
                    still = still,
                    clearUntil = reach + local - with(density) { FROST_LEAD.toPx() },
                    feather = FROST_FEATHER,
                    across = wide,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // Over the clear part only, so the camera stays put: a tap opens it.
        val clear = with(density) { local.coerceAtLeast(0f).toDp() }
        Box(
            (if (wide) Modifier.fillMaxHeight().width(clear) else Modifier.fillMaxWidth().height(clear))
                .pointerInput(Unit) {
                    detectTapGestures {
                        haptics.snap()
                        currentOpen()
                    }
                },
        )
    }
}

/** How far before the options the frost starts to come on, and over how much it comes fully on. */
private val FROST_LEAD = 72.dp
private val FROST_FEATHER = 128.dp

/** How far the options are pulled down to open the plate, how much they give, and a fling that opens it too. */
private val PULL_TO_OPEN = 88.dp
private const val PULL_RESISTANCE = 0.6f
private const val FLING_TO_OPEN = 1800f

/** How long after the plate is shown it's pictured for its frost (it has drawn by then). */
private const val PLATE_SETTLE_MILLIS = 400L

/** Says what the plate behind does: tap it, or pull the options down, for an empty one. */
@Composable
private fun EmptyPlateHint(modifier: Modifier = Modifier) {
    Row(
        modifier.glass(PillShape, blur = false).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.home_empty_plate_hint), style = MaterialTheme.typography.labelMedium)
    }
}
