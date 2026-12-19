package com.orcamobile.feature.devices

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.CenteredTabs
import com.orcamobile.core.designsystem.component.FilledTonalButton
import com.orcamobile.core.designsystem.component.FitColumn
import com.orcamobile.core.designsystem.component.ListGroup
import com.orcamobile.core.designsystem.component.ListRow
import com.orcamobile.core.designsystem.component.OutlinedButton
import com.orcamobile.core.designsystem.component.StatusCard
import com.orcamobile.core.designsystem.component.Switch
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.component.groupItemShape
import com.orcamobile.core.designsystem.component.rememberAskForNotifications
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.model.Axis
import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.Heater
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrintRecord
import com.orcamobile.core.model.PrinterFile
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.model.Timelapse
import com.orcamobile.core.model.TimelapseState
import java.text.DateFormat
import java.util.Date

@Composable
fun PrinterRoute(
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenRemoteAccess: () -> Unit,
    viewModel: PrinterViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    PrinterScreen(state, viewModel::onIntent, onBack, onEdit, onOpenRemoteAccess)
}

/** One printer, as the desktop's Device tab shows it: status, camera, controls, files and history. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrinterScreen(
    state: PrinterUiState,
    onIntent: (PrinterIntent) -> Unit,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenRemoteAccess: () -> Unit = {},
) {
    val printer = state.printer
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(printer?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ReachTag(state.reach)
                            state.status?.let { Text(statusText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.devices_back)) }
                },
                actions = {
                    if (printer != null) {
                        IconButton(onClick = { onEdit(printer.id) }) { Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.devices_edit_title)) }
                    }
                },
            )
        },
    ) { padding ->
        // Tabs instead of one long page: the print, the controls, the files, the console.
        val status = state.status
        val abilities = state.abilities
        val tabs = buildList {
            add(PrinterTab.PRINT)
            if (status != null) {
                val controls = abilities.fans.isNotEmpty() || abilities.speed != null || abilities.light || abilities.home || abilities.jog
                if (status.heaters.isNotEmpty() || controls || status.filamentSlots.isNotEmpty()) add(PrinterTab.CONTROL)
                if (abilities.files || abilities.history) add(PrinterTab.FILES)
                if (abilities.console) add(PrinterTab.CONSOLE)
            }
        }
        var chosen by rememberSaveable { mutableStateOf(PrinterTab.PRINT) }
        val tab = chosen.takeIf { it in tabs } ?: PrinterTab.PRINT
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.problem?.let { problem ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(problem, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onIntent(PrinterIntent.DismissProblem) }) { Text(stringResource(R.string.devices_ok)) }
                        }
                    }
                }
                if (awayFromIt(status, state.reach)) {
                    // Not a fault to read about: the phone is away, and here is how to reach it.
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                        AwayNotice(onSetUp = onOpenRemoteAccess, modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp))
                    }
                } else {
                    (status?.link as? PrinterLink.Offline)?.let { offline ->
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                            Text(
                                offline.reason ?: stringResource(R.string.devices_offline_body),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                            )
                        }
                    }
                }
                status?.message?.let { message ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                        Text(message, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.fillMaxWidth().padding(12.dp))
                    }
                }
            }
            if (tabs.size > 1) {
                CenteredTabs(
                    titles = tabs.map { stringResource(it.label) },
                    selected = tabs.indexOf(tab),
                    onSelect = { chosen = tabs[it] },
                )
            }
            // The files and the print history can run to hundreds of rows: a lazy list, which lays
            // out and draws only the rows on screen (so a fling and the stretch at its ends stay smooth).
            if (status != null && tab == PrinterTab.FILES) {
                FilesTab(
                    files = state.files.takeIf { abilities.files },
                    history = state.history.takeIf { abilities.history },
                    showTimelapses = abilities.timelapses,
                    timelapses = state.timelapses,
                    onIntent = onIntent,
                    canPrint = !status.machine.active && status.link == PrinterLink.Online,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else FitColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                if (status == null) {
                    Text(stringResource(R.string.devices_upload_only_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@FitColumn
                }
                val online = status.link == PrinterLink.Online
                when (tab) {
                    PrinterTab.PRINT -> {
                        if (abilities.camera) {
                            CameraCard(
                                camera = state.camera,
                                enabled = online,
                                // The chamber light by the picture, to see what's printing.
                                light = if (abilities.light) status.lightOn == true else null,
                                onLight = { onIntent(PrinterIntent.SetLight(it)) },
                                onToggle = { onIntent(PrinterIntent.ToggleCamera) },
                            )
                        }
                        JobCard(status, abilities, state.watching, onIntent)
                        listOfNotNull(status.model, status.firmware?.let { stringResource(R.string.devices_firmware, it) }).takeIf { it.isNotEmpty() }?.let {
                            Text(
                                it.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }
                    }
                    PrinterTab.CONTROL -> {
                        if (status.heaters.isNotEmpty()) TemperatureCard(status.heaters, abilities.heaters, onIntent)
                        if (abilities.fans.isNotEmpty() || abilities.speed != null || abilities.light || abilities.home || abilities.jog) {
                            ControlsCard(status, abilities, onIntent)
                        }
                        if (status.filamentSlots.isNotEmpty()) FilamentCard(status)
                    }
                    PrinterTab.FILES -> Unit // FilesTab, above
                    PrinterTab.CONSOLE -> ConsoleCard(state.console, abilities.consoleOutput, enabled = online, onIntent)
                }
            }
        }
    }
}

/** The printer page's tabs. */
private enum class PrinterTab(@StringRes val label: Int) {
    PRINT(R.string.devices_tab_print),
    CONTROL(R.string.devices_tab_control),
    FILES(R.string.devices_tab_files),
    CONSOLE(R.string.devices_tab_console),
}

/**
 * The printer's camera: shown on request, its picture fading out at its edges
 * into the card (no frame), with the chamber light's switch beside the
 * button that hides it. [light]: whether the light is on (null: no light).
 */
@Composable
private fun CameraCard(camera: CameraUi, enabled: Boolean, light: Boolean?, onLight: (Boolean) -> Unit, onToggle: () -> Unit) {
    StatusCard(title = stringResource(R.string.devices_camera)) {
        when (camera) {
            CameraUi.Off -> OutlinedButton(onClick = onToggle, enabled = enabled) { Text(stringResource(R.string.devices_camera_show)) }
            CameraUi.Starting -> CircularProgressIndicator(Modifier.size(24.dp))
            is CameraUi.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(camera.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onToggle, enabled = enabled) { Text(stringResource(R.string.devices_camera_retry)) }
            }
            is CameraUi.Showing -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .featheredEdges(CAMERA_FEATHER)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    val frame = camera.frame
                    if (frame == null) CircularProgressIndicator() else Image(frame, contentDescription = stringResource(R.string.devices_camera), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onToggle) { Text(stringResource(R.string.devices_camera_hide)) }
                    Spacer(Modifier.weight(1f))
                    if (light != null) {
                        Text(stringResource(R.string.devices_light), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 10.dp))
                        Switch(checked = light, onCheckedChange = onLight, enabled = enabled)
                    }
                }
            }
        }
    }
}

/**
 * Fades what's drawn out to transparent over [feather] at every edge, so a
 * picture melts into what's around it instead of ending on a hard line.
 */
private fun Modifier.featheredEdges(feather: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val across = (feather.toPx() / size.width).coerceIn(0f, 0.5f)
        val down = (feather.toPx() / size.height).coerceIn(0f, 0.5f)
        drawRect(
            Brush.horizontalGradient(0f to Color.Transparent, across to Color.Black, 1f - across to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, down to Color.Black, 1f - down to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }

/** How far the camera's picture fades out at its edges. */
private val CAMERA_FEATHER = 28.dp

@Composable
private fun JobCard(status: PrinterState, abilities: PrinterAbilities, watching: Boolean, onIntent: (PrinterIntent) -> Unit) {
    var confirmStop by remember { mutableStateOf(false) }
    StatusCard(title = statusText(status)) {
        val job = status.job
        if (job == null) {
            Text(stringResource(R.string.devices_no_job), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(job.fileName, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            job.progress?.let { progress ->
                LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth())
                Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            }
            val details = listOfNotNull(
                if (job.currentLayer != null && job.totalLayers != null) stringResource(R.string.devices_layer, job.currentLayer!!, job.totalLayers!!) else null,
                job.elapsedSeconds?.let { stringResource(R.string.devices_elapsed, duration(it)) },
                job.remainingSeconds?.takeIf { status.machine.active }?.let { stringResource(R.string.devices_left, duration(it)) },
            )
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (abilities.jobs && status.machine.active && status.link == PrinterLink.Online) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.machine == MachineState.PAUSED) {
                    FilledTonalButton(onClick = { onIntent(PrinterIntent.Resume) }) { Text(stringResource(R.string.devices_resume)) }
                } else {
                    FilledTonalButton(onClick = { onIntent(PrinterIntent.Pause) }, enabled = status.machine == MachineState.PRINTING) {
                        Text(stringResource(R.string.devices_pause))
                    }
                }
                OutlinedButton(onClick = { confirmStop = true }, enabled = status.machine != MachineState.STOPPING) { Text(stringResource(R.string.devices_stop)) }
            }
        }
        if (status.machine.active || watching) {
            val askForNotifications = rememberAskForNotifications()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.devices_notify_when_done), modifier = Modifier.weight(1f))
                Switch(checked = watching, onCheckedChange = { on ->
                    if (on) askForNotifications()
                    onIntent(PrinterIntent.ToggleWatch)
                })
            }
        }
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.devices_stop_title)) },
            text = { Text(stringResource(R.string.devices_stop_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    onIntent(PrinterIntent.Stop)
                }) { Text(stringResource(R.string.devices_stop)) }
            },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.devices_keep_printing)) } },
        )
    }
}

@Composable
private fun TemperatureCard(heaters: List<Heater>, settable: Set<HeaterKind>, onIntent: (PrinterIntent) -> Unit) {
    var editing by remember { mutableStateOf<Heater?>(null) }
    StatusCard(title = stringResource(R.string.devices_temperatures)) {
        ListGroup(items = heaters) { heater ->
            ListRow(
                title = heaterName(heater.kind),
                supporting = if (heater.target > 0) "${heater.current.toInt()}° → ${heater.target.toInt()}°" else "${heater.current.toInt()}°",
                onClick = if (heater.kind in settable) ({ editing = heater }) else null,
            )
        }
    }
    editing?.let { heater ->
        var text by remember(heater.kind) { mutableStateOf(heater.target.toInt().toString()) }
        val max = heater.maxTarget?.toInt() ?: 300
        val value = text.toIntOrNull()
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.devices_set_temperature, heaterName(heater.kind))) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(3) },
                    suffix = { Text("°C") },
                    supportingText = { Text(stringResource(R.string.devices_temperature_hint, max)) },
                    isError = value == null || value > max,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onIntent(PrinterIntent.SetTemperature(heater.kind, value ?: 0))
                    editing = null
                }, enabled = value != null && value <= max) { Text(stringResource(R.string.devices_set)) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.devices_cancel)) } },
        )
    }
}

@Composable
private fun ControlsCard(status: PrinterState, abilities: PrinterAbilities, onIntent: (PrinterIntent) -> Unit) {
    val online = status.link == PrinterLink.Online
    StatusCard(title = stringResource(R.string.devices_controls)) {
        abilities.speed?.let { range ->
            PercentSlider(stringResource(R.string.devices_speed), status.speedPercent ?: 100, range, online) { onIntent(PrinterIntent.SetSpeed(it)) }
        }
        for (fan in listOf(FanKind.PART, FanKind.AUXILIARY, FanKind.CHAMBER).filter { it in abilities.fans }) {
            PercentSlider(fanName(fan), status.fans.firstOrNull { it.kind == fan }?.percent ?: 0, 0..100, online) { onIntent(PrinterIntent.SetFan(fan, it)) }
        }
        if (abilities.light) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.devices_light), modifier = Modifier.weight(1f))
                Switch(checked = status.lightOn == true, onCheckedChange = { onIntent(PrinterIntent.SetLight(it)) }, enabled = online)
            }
        }
        if (abilities.home) {
            OutlinedButton(onClick = { onIntent(PrinterIntent.Home) }, enabled = online && !status.machine.active) { Text(stringResource(R.string.devices_home)) }
        }
        if (abilities.jog) JogPad(enabled = online && !status.machine.active, onIntent)
    }
}

/** Moves the toolhead by a chosen step, as the desktop's and Mainsail's jog controls. */
@Composable
private fun JogPad(enabled: Boolean, onIntent: (PrinterIntent) -> Unit) {
    var step by remember { mutableStateOf(JOG_STEPS[1]) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.devices_jog), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in JOG_STEPS) {
                FilterChip(selected = step == choice, onClick = { step = choice }, label = { Text(stringResource(R.string.devices_jog_step, formatStep(choice))) })
            }
        }
        for (axis in Axis.entries) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(axis.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.size(width = 24.dp, height = 24.dp))
                OutlinedButton(onClick = { onIntent(PrinterIntent.Jog(axis, -step)) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("−${formatStep(step)}")
                }
                OutlinedButton(onClick = { onIntent(PrinterIntent.Jog(axis, step)) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("+${formatStep(step)}")
                }
            }
        }
    }
}

private val JOG_STEPS = listOf(0.1, 1.0, 10.0, 50.0)

private fun formatStep(step: Double) = if (step % 1.0 == 0.0) step.toInt().toString() else step.toString()

/** G-code to the printer, and what it answers when it does. */
@Composable
private fun ConsoleCard(lines: List<String>?, answers: Boolean, enabled: Boolean, onIntent: (PrinterIntent) -> Unit) {
    StatusCard(title = stringResource(R.string.devices_console)) {
        if (lines == null) {
            OutlinedButton(onClick = { onIntent(PrinterIntent.ToggleConsole) }) { Text(stringResource(R.string.devices_console_open)) }
            return@StatusCard
        }
        if (!answers) Text(stringResource(R.string.devices_console_no_answers), style = MaterialTheme.typography.bodySmall)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            val scroll = rememberScrollState()
            LaunchedEffect(lines.size) { scroll.scrollTo(scroll.maxValue) }
            Column(Modifier.heightIn(min = 80.dp, max = 240.dp).verticalScroll(scroll).padding(8.dp)) {
                for (line in lines) Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        var gcode by remember { mutableStateOf("") }
        val send = {
            onIntent(PrinterIntent.SendGcode(gcode))
            gcode = ""
        }
        OutlinedTextField(
            value = gcode,
            onValueChange = { gcode = it },
            label = { Text(stringResource(R.string.devices_console_gcode)) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Characters),
            keyboardActions = KeyboardActions(onSend = { send() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = send, enabled = enabled && gcode.isNotBlank()) { Text(stringResource(R.string.devices_console_send)) }
            TextButton(onClick = { onIntent(PrinterIntent.ToggleConsole) }) { Text(stringResource(R.string.devices_console_close)) }
        }
    }
}

/** A percentage that is sent when the finger lifts, not on every step. */
@Composable
private fun PercentSlider(label: String, value: Int, range: IntRange, enabled: Boolean, onSet: (Int) -> Unit) {
    var dragging by remember { mutableStateOf(false) }
    var shown by remember { mutableFloatStateOf(value.toFloat()) }
    if (!dragging) shown = value.toFloat()
    Column {
        Row {
            Text(label, modifier = Modifier.weight(1f))
            Text("${shown.toInt()}%", style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = shown.coerceIn(range.first.toFloat(), range.last.toFloat()),
            onValueChange = {
                dragging = true
                shown = it
            },
            onValueChangeFinished = {
                dragging = false
                onSet(shown.toInt())
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            enabled = enabled,
        )
    }
}

@Composable
private fun FilamentCard(status: PrinterState) {
    StatusCard(title = stringResource(R.string.devices_filament)) {
        status.filamentSlots.forEach { slot ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val colour = slot.colour?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: Color.Gray
                Box(Modifier.size(20.dp).background(if (slot.loaded) colour else Color.Transparent, OctagonShape))
                Text(
                    stringResource(R.string.devices_slot, slot.index + 1) + " · " +
                        (if (slot.loaded) listOfNotNull(slot.type, slot.name).joinToString(" ").ifBlank { stringResource(R.string.devices_slot_loaded) } else stringResource(R.string.devices_slot_empty)),
                    style = if (slot.active) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                    color = if (slot.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/**
 * The Files tab: the files on the printer (a tap prints or deletes one) and
 * the recent prints, each a titled run of rows on glass, laid out lazily.
 * Null: the printer doesn't offer that list.
 */
@Composable
private fun FilesTab(
    files: ListUi<PrinterFile>?,
    history: ListUi<PrintRecord>?,
    showTimelapses: Boolean,
    timelapses: Map<String, TimelapseSave>,
    onIntent: (PrinterIntent) -> Unit,
    canPrint: Boolean,
    modifier: Modifier = Modifier,
) {
    var chosen by remember { mutableStateOf<PrinterFile?>(null) }
    // The sections open, by key: all shut at first, so the three fit without scrolling.
    var open by rememberSaveable { mutableStateOf(emptySet<String>()) }
    fun toggle(key: String) {
        open = if (key in open) open - key else open + key
    }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val finished = stringResource(R.string.devices_finished)
    val cancelled = stringResource(R.string.devices_cancelled)
    val failed = stringResource(R.string.devices_error)
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (files != null) {
            listSection(
                key = "files",
                expanded = "files" in open,
                onToggle = { toggle("files") },
                title = { stringResource(R.string.devices_files) },
                list = files,
                rows = { loaded -> loaded.filterNot { it.isFolder } },
                rowKey = { index, file -> "file:$index:${file.name}" },
                empty = { stringResource(R.string.devices_files_none) },
                show = { stringResource(R.string.devices_files_show) },
                onLoad = { onIntent(PrinterIntent.LoadFiles) },
            ) { file ->
                ListRow(
                    title = file.name,
                    supporting = file.sizeBytes?.let { "%.1f MB".format(it / 1_048_576.0) },
                    onClick = { chosen = file },
                )
            }
        }
        if (history != null && showTimelapses) {
            if (files != null) item(key = "timelapses:gap") { Spacer(Modifier.height(16.dp)) }
            // The prints with a video to download, from the same history: one load shows both lists.
            // Not the ones still being made, failed or deleted (the printer marks prints recorded
            // without a time-lapse as failed ones too).
            listSection(
                key = "timelapses",
                expanded = "timelapses" in open,
                onToggle = { toggle("timelapses") },
                title = { stringResource(R.string.devices_timelapses) },
                list = history,
                rows = { prints -> prints.filter { it.timelapse?.state == TimelapseState.READY } },
                rowKey = { index, record -> "timelapse:$index:${record.id}" },
                empty = { stringResource(R.string.devices_timelapses_none) },
                show = { stringResource(R.string.devices_timelapses_show) },
                onLoad = { onIntent(PrinterIntent.LoadHistory) },
            ) { record ->
                val save = timelapses[record.id]
                ListRow(
                    title = record.fileName,
                    supporting = listOfNotNull(
                        record.startedEpochSeconds?.let { format.format(Date(it * 1000)) },
                        timelapseNote(record.timelapse, save),
                    ).joinToString(" · "),
                    trailing = { TimelapseActions(save, onSave = { onIntent(PrinterIntent.SaveTimelapse(record)) }) },
                )
            }
        }
        if (history != null) {
            if (files != null || showTimelapses) item(key = "gap") { Spacer(Modifier.height(16.dp)) }
            listSection(
                key = "history",
                expanded = "history" in open,
                onToggle = { toggle("history") },
                title = { stringResource(R.string.devices_history) },
                list = history,
                rows = { it.take(RECENT_PRINTS) },
                rowKey = { index, record -> "print:$index:${record.fileName}" },
                empty = { stringResource(R.string.devices_history_none) },
                show = { stringResource(R.string.devices_history_show) },
                onLoad = { onIntent(PrinterIntent.LoadHistory) },
            ) { record ->
                val outcome = when (record.outcome) {
                    MachineState.FINISHED -> finished
                    MachineState.CANCELLED -> cancelled
                    MachineState.ERROR -> record.reason ?: failed
                    else -> ""
                }
                ListRow(
                    title = record.fileName,
                    supporting = listOfNotNull(record.startedEpochSeconds?.let { format.format(Date(it * 1000)) }, outcome.ifBlank { null }).joinToString(" · "),
                )
            }
        }
    }
    chosen?.let { file ->
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text(file.name) },
            confirmButton = {
                TextButton(onClick = {
                    onIntent(PrinterIntent.PrintFile(file))
                    chosen = null
                }, enabled = canPrint) { Text(stringResource(R.string.devices_print)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    onIntent(PrinterIntent.DeleteFile(file))
                    chosen = null
                }) { Text(stringResource(R.string.devices_delete)) }
            },
        )
    }
}

/** What a print's time-lapse is at, for its history row; null when there's nothing to say. */
@Composable
private fun timelapseNote(timelapse: Timelapse?, save: TimelapseSave?): String? = when {
    save is TimelapseSave.Failed -> save.message
    save is TimelapseSave.Saved -> stringResource(R.string.devices_timelapse_saved)
    save is TimelapseSave.Preparing -> stringResource(R.string.devices_timelapse_preparing)
    save is TimelapseSave.Saving -> stringResource(R.string.devices_timelapse_downloading)
    timelapse?.state == TimelapseState.READY -> stringResource(R.string.devices_timelapse_ready)
    else -> null
}

/**
 * A print's time-lapse, to save to the phone's Movies; while saving, how far it is; once
 * saved, to play or share.
 */
@Composable
private fun TimelapseActions(save: TimelapseSave?, onSave: () -> Unit) {
    val context = LocalContext.current
    when (save) {
        TimelapseSave.Preparing -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        is TimelapseSave.Saving -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            val progress = save.progress
            if (progress == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        is TimelapseSave.Saved -> {
            val video = Uri.parse(save.uri)
            IconButton(onClick = { context.startVideo(Intent(Intent.ACTION_VIEW).setDataAndType(video, VIDEO_MP4)) }) {
                Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.devices_timelapse_play))
            }
            IconButton(onClick = {
                // The app it goes to may read the video: the grant travels with it.
                val send = Intent(Intent.ACTION_SEND).setType(VIDEO_MP4).putExtra(Intent.EXTRA_STREAM, video)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(null, video)
                context.startVideo(Intent.createChooser(send, null))
            }) {
                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.devices_timelapse_share))
            }
        }
        else -> TextButton(onClick = onSave) {
            Text(stringResource(if (save is TimelapseSave.Failed) R.string.devices_timelapse_retry else R.string.devices_timelapse_save))
        }
    }
}

private const val VIDEO_MP4 = "video/mp4"

/** A section's title, to open or shut it: its name, how many rows once loaded, and a turning chevron. */
@Composable
private fun SectionHeader(title: String, count: Int?, expanded: Boolean, action: String, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = action, role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        if (count != null) {
            Text("$count", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        }
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = action,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(turn),
        )
    }
}

/** Recent prints shown; the history goes further back, for the time-lapses. */
private const val RECENT_PRINTS = 20

private fun Context.startVideo(intent: Intent) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
}

/**
 * A titled list as lazy items, opened and shut from its title. Open: (as [list]
 * stands) a progress bar, why it failed, a line saying it's empty, or its rows,
 * each on its own piece of glass cut to sit as one group with the rest. Opening it
 * loads it the first time; once loaded the title says how many rows it has.
 */
private fun <T> LazyListScope.listSection(
    key: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    title: @Composable () -> String,
    list: ListUi<T>,
    rows: (List<T>) -> List<T>,
    rowKey: (Int, T) -> Any,
    empty: @Composable () -> String,
    show: @Composable () -> String,
    onLoad: () -> Unit,
    row: @Composable (T) -> Unit,
) {
    item(key = "$key:title") {
        val count = (list as? ListUi.Loaded)?.let { rows(it.items).size }
        SectionHeader(
            title = title(),
            count = count,
            expanded = expanded,
            action = if (expanded) stringResource(R.string.devices_section_hide) else show(),
            onClick = onToggle,
        )
    }
    if (!expanded) return
    when (list) {
        // Opened and not loaded yet: loaded now, once.
        ListUi.NotLoaded -> item(key = "$key:load") {
            LaunchedEffect(Unit) { onLoad() }
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        ListUi.Loading -> item(key = "$key:loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        is ListUi.Failed -> item(key = "$key:failed") {
            Column {
                Text(list.message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onLoad) { Text(stringResource(R.string.devices_section_retry)) }
            }
        }
        is ListUi.Loaded -> {
            val shown = rows(list.items)
            if (shown.isEmpty()) {
                item(key = "$key:empty") { Text(empty(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                itemsIndexed(shown, key = { index, item -> rowKey(index, item) }) { index, item ->
                    Box(Modifier.fillMaxWidth().glass(groupItemShape(index, shown.size))) { row(item) }
                }
            }
        }
    }
}
