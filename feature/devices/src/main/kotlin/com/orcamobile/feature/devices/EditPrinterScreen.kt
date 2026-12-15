package com.orcamobile.feature.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.DropdownField
import com.orcamobile.core.designsystem.component.FitColumn
import com.orcamobile.core.designsystem.component.ListGroup
import com.orcamobile.core.designsystem.component.ListRow
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.SectionHeader
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.model.HostField
import com.orcamobile.core.model.PrintHostType

@Composable
fun EditPrinterRoute(onDone: () -> Unit, onRemoved: () -> Unit = onDone, viewModel: EditPrinterViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                EditPrinterEvent.Done -> onDone()
                EditPrinterEvent.Removed -> onRemoved()
            }
        }
    }
    EditPrinterScreen(state, viewModel::onIntent, onBack = onDone)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditPrinterScreen(state: EditPrinterUiState, onIntent: (EditPrinterIntent) -> Unit, onBack: () -> Unit) {
    var confirmRemove by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(stringResource(if (state.editing == null) R.string.devices_add_title else R.string.devices_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.devices_back)) }
                },
                actions = {
                    if (state.editing != null) TextButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.devices_remove)) }
                },
            )
        },
    ) { padding ->
        // Adding: the printers found, or one by its address, side by side instead of one long page.
        val adding = state.editing == null
        var byAddress by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (adding) {
                val modes = listOf(R.string.devices_found, R.string.devices_by_address)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    modes.forEachIndexed { index, label ->
                        SegmentedButton(
                            selected = byAddress == (index == 1),
                            onClick = { byAddress = index == 1 },
                            shape = SegmentedButtonDefaults.itemShape(index, modes.size, baseShape = OctagonShape),
                            icon = {},
                        ) { Text(stringResource(label), maxLines = 1) }
                    }
                }
            }
            FitColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (adding && !byAddress) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader(stringResource(R.string.devices_found), modifier = Modifier.weight(1f))
                    TextButton(onClick = { onIntent(EditPrinterIntent.Scan) }, enabled = !state.scanning) {
                        Text(stringResource(R.string.devices_scan_again))
                    }
                }
                if (state.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.found.isEmpty()) {
                    Text(
                        stringResource(if (state.scanning) R.string.devices_scanning else R.string.devices_found_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ListGroup(items = state.found) { printer ->
                        ListRow(
                            title = printer.name,
                            supporting = listOfNotNull(printer.model, printer.host.baseUrl).joinToString(" · "),
                            onClick = {
                                onIntent(EditPrinterIntent.Use(printer))
                                // Its details filled in, to check and save.
                                byAddress = true
                            },
                        )
                    }
                }
                return@FitColumn
            }
            OutlinedTextField(
                value = state.name,
                onValueChange = { onIntent(EditPrinterIntent.SetName(it)) },
                label = { Text(stringResource(R.string.devices_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownField(
                label = stringResource(R.string.devices_type),
                options = HOST_TYPES.map { it.displayName },
                selected = state.type.displayName,
                onSelect = { name -> HOST_TYPES.firstOrNull { it.displayName == name }?.let { onIntent(EditPrinterIntent.SetType(it)) } },
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.type.needsAddress) {
                OutlinedTextField(
                    value = state.address,
                    onValueChange = { onIntent(EditPrinterIntent.SetAddress(it)) },
                    label = { Text(stringResource(R.string.devices_address)) },
                    placeholder = { Text("192.168.1.50") },
                    supportingText = { Text(stringResource(R.string.devices_address_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            HostFields(state, onIntent)
            if (state.pairable) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TonalPillButton(
                        stringResource(R.string.devices_request_access),
                        onClick = { onIntent(EditPrinterIntent.RequestAccess) },
                        enabled = state.pairing != ConnectionTest.Testing,
                    )
                    when (val pairing = state.pairing) {
                        ConnectionTest.Idle -> Unit
                        ConnectionTest.Testing -> Text(stringResource(R.string.devices_request_access_waiting), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        is ConnectionTest.Passed -> Text(stringResource(R.string.devices_request_access_granted), color = MaterialTheme.colorScheme.primary)
                        is ConnectionTest.Failed -> Text(pairing.message, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TonalPillButton(
                    stringResource(R.string.devices_test),
                    onClick = { onIntent(EditPrinterIntent.Test) },
                    enabled = state.host != null && state.test != ConnectionTest.Testing,
                )
                when (val test = state.test) {
                    ConnectionTest.Idle -> Unit
                    ConnectionTest.Testing -> LinearProgressIndicator(Modifier.weight(1f))
                    is ConnectionTest.Passed -> Text(test.description, color = MaterialTheme.colorScheme.primary)
                    is ConnectionTest.Failed -> Text(test.message, color = MaterialTheme.colorScheme.error)
                }
            }
            }
            if (!adding || byAddress) {
                PrimaryPillButton(
                    stringResource(R.string.devices_save),
                    onClick = { onIntent(EditPrinterIntent.Save) },
                    enabled = state.canSave,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.devices_remove_title, state.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    onIntent(EditPrinterIntent.Remove)
                }) { Text(stringResource(R.string.devices_remove)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.devices_cancel)) } },
        )
    }
}

/** What the host type asks for besides the address, labelled as that host calls it. */
@Composable
private fun HostFields(state: EditPrinterUiState, onIntent: (EditPrinterIntent) -> Unit) {
    val fields = state.type.fields
    if (HostField.API_KEY in fields) {
        HostTextField(
            value = state.apiKey,
            label = stringResource(
                when (state.type) {
                    PrintHostType.FLASHFORGE -> R.string.devices_check_code
                    PrintHostType.BAMBU_LAN -> R.string.devices_access_code
                    PrintHostType.CREALITY_PRINT -> R.string.devices_token
                    else -> R.string.devices_api_key
                },
            ),
            secret = false,
        ) { onIntent(EditPrinterIntent.SetApiKey(it)) }
    }
    if (HostField.USER in fields) {
        HostTextField(state.user, stringResource(if (state.type == PrintHostType.ULTIMAKER) R.string.devices_access_id else R.string.devices_user), secret = false) {
            onIntent(EditPrinterIntent.SetUser(it))
        }
    }
    if (HostField.PASSWORD in fields) {
        HostTextField(state.password, stringResource(if (state.type == PrintHostType.ULTIMAKER) R.string.devices_access_key else R.string.devices_password), secret = true) {
            onIntent(EditPrinterIntent.SetPassword(it))
        }
    }
    if (HostField.BAUD_RATE in fields) {
        OutlinedTextField(
            value = state.device,
            onValueChange = { onIntent(EditPrinterIntent.SetDevice(it.filter(Char::isDigit))) },
            label = { Text(stringResource(R.string.devices_baud_rate)) },
            placeholder = { Text("115200") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (HostField.DEVICE in fields) {
        HostTextField(state.device, stringResource(if (state.type == PrintHostType.REPETIER) R.string.devices_repetier_printer else R.string.devices_serial), secret = false) {
            onIntent(EditPrinterIntent.SetDevice(it))
        }
    }
    hostHint(state.type)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun HostTextField(value: String, label: String, secret: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** What to know about a host type's fields. */
private fun hostHint(type: PrintHostType): Int? = when (type) {
    PrintHostType.PRUSA_LINK -> R.string.devices_hint_prusalink
    PrintHostType.DUET -> R.string.devices_hint_duet
    PrintHostType.ULTIMAKER -> R.string.devices_hint_ultimaker
    PrintHostType.REPETIER -> R.string.devices_hint_repetier
    PrintHostType.FLASHFORGE -> R.string.devices_hint_flashforge
    PrintHostType.FLASH_AIR -> R.string.devices_hint_flashair
    PrintHostType.BAMBU_LAN -> R.string.devices_hint_bambu
    PrintHostType.USB_SERIAL -> R.string.devices_hint_usb
    else -> null
}

/** The connections the app can make, in the order it offers them. */
private val HOST_TYPES = PrintHostType.entries.toList()
