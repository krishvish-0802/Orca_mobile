package com.orcamobile.feature.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.StatusCard
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.designsystem.glass.LocalFloatingBarInset
import com.orcamobile.core.designsystem.theme.rise
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.QueuedSend
import com.orcamobile.core.model.SendStatus

@Composable
fun PrintersRoute(
    /** Null where Printers is a tab (nothing to go back to). */
    onBack: (() -> Unit)?,
    onOpenPrinter: (String) -> Unit,
    onAddPrinter: () -> Unit,
    onOpenRemoteAccess: () -> Unit,
    viewModel: PrintersViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    PrintersScreen(state, viewModel::onIntent, onBack, onOpenPrinter, onAddPrinter, onOpenRemoteAccess)
}

/** The Device tab: every printer, what it's doing, and the one prints go to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintersScreen(
    state: PrintersUiState,
    onIntent: (PrintersIntent) -> Unit,
    onBack: (() -> Unit)?,
    onOpenPrinter: (String) -> Unit,
    onAddPrinter: () -> Unit,
    onOpenRemoteAccess: () -> Unit = {},
) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(stringResource(R.string.devices_title)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.devices_back)) }
                    }
                },
            )
        },
        floatingActionButton = {
            PrimaryPillButton(
                text = stringResource(R.string.devices_add),
                onClick = onAddPrinter,
                icon = Icons.Filled.Add,
                modifier = Modifier.padding(bottom = LocalFloatingBarInset.current),
            )
        },
        floatingActionButtonPosition = FabPosition.Center,
    ) { padding ->
        when {
            state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(padding))
            state.printers.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.devices_empty_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.devices_empty_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 96.dp + LocalFloatingBarInset.current),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.sends.isNotEmpty()) {
                    item(key = "sends") { SendsCard(state.sends, onIntent) }
                }
                itemsIndexed(state.printers, key = { _, card -> card.printer.id }) { index, card ->
                    // Each rises in after the one before; added, removed or reordered, they glide.
                    Box(Modifier.animateItem().rise(index)) {
                        PrinterCardView(
                            card,
                            onOpen = { onOpenPrinter(card.printer.id) },
                            onSelect = { onIntent(PrintersIntent.Select(card.printer.id)) },
                            onOpenRemoteAccess = onOpenRemoteAccess,
                        )
                    }
                }
                item(key = "remote") {
                    Box(Modifier.animateItem().rise(state.printers.size)) { RemoteAccessCard(onOpenRemoteAccess) }
                }
            }
        }
    }
}

@Composable
private fun PrinterCardView(card: PrinterCard, onOpen: () -> Unit, onSelect: () -> Unit, onOpenRemoteAccess: () -> Unit) {
    GlassSurface(onClick = onOpen, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(card.printer.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        ReachTag(card.reach)
                    }
                    Text(
                        "${card.printer.host.type.displayName} · ${card.printer.host.baseUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                RadioButton(selected = card.selected, onClick = onSelect)
            }
            val printerState = card.state
            if (awayFromIt(printerState, card.reach)) {
                AwayNotice(onSetUp = onOpenRemoteAccess)
                return@Column
            }
            if (printerState == null) {
                Text(stringResource(R.string.devices_upload_only), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Text(statusText(printerState), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            printerState.job?.let { job ->
                Text(job.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                job.progress?.let { LinearProgressIndicator(progress = { it.toFloat() }, modifier = Modifier.fillMaxWidth()) }
                job.remainingSeconds?.takeIf { printerState.machine.active }?.let {
                    Text(stringResource(R.string.devices_left, duration(it)), style = MaterialTheme.typography.bodySmall)
                }
            }
            val temps = printerState.heaters.filter { it.kind != HeaterKind.CHAMBER || it.current > 0 }
            if (temps.isNotEmpty() && printerState.online) {
                Text(
                    temps.map { "${heaterName(it.kind)} ${it.current.toInt()}°" }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The way to the remote access guide, below the printers. */
@Composable
private fun RemoteAccessCard(onOpen: () -> Unit) {
    GlassSurface(onClick = onOpen, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.devices_remote_entry_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.devices_remote_entry_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The send queue: what is waiting, going and done, with cancel. */
@Composable
private fun SendsCard(sends: List<QueuedSend>, onIntent: (PrintersIntent) -> Unit) {
    StatusCard(title = stringResource(R.string.devices_sends)) {
        for (send in sends.takeLast(MAX_SENDS_SHOWN)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.devices_send_to, send.request.remoteName, send.request.printer.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val status = send.status
                    Text(
                        when (status) {
                            SendStatus.Queued -> stringResource(R.string.devices_send_queued)
                            is SendStatus.Sending -> stringResource(R.string.devices_send_sending, status.percent)
                            is SendStatus.Sent -> stringResource(if (status.printing) R.string.devices_send_printing else R.string.devices_send_sent)
                            is SendStatus.Failed -> status.message
                            SendStatus.Cancelled -> stringResource(R.string.devices_send_cancelled)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status is SendStatus.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (status is SendStatus.Sending) LinearProgressIndicator(progress = { status.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
                if (!send.status.finished) {
                    TextButton(onClick = { onIntent(PrintersIntent.CancelSend(send.id)) }) { Text(stringResource(R.string.devices_cancel)) }
                }
            }
        }
        if (sends.any { it.status.finished }) {
            TextButton(onClick = { onIntent(PrintersIntent.ClearFinishedSends) }) { Text(stringResource(R.string.devices_sends_clear)) }
        }
    }
}

private const val MAX_SENDS_SHOWN = 5
