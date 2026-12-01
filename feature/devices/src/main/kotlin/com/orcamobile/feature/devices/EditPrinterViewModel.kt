package com.orcamobile.feature.devices

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orcamobile.core.domain.printer.PrintHostClientFactory
import com.orcamobile.core.domain.printer.PrinterDiscovery
import com.orcamobile.core.domain.printer.PrinterRepository
import com.orcamobile.core.domain.usecase.TestPrintHostUseCase
import com.orcamobile.core.model.DiscoveredPrinter
import com.orcamobile.core.model.HostField
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.SavedPrinter
import com.orcamobile.core.model.USB_ADDRESS
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** The argument naming the printer to edit; absent to add one. */
const val DEVICES_PRINTER_ARG = "printer"

data class EditPrinterUiState(
    /** Editing a saved printer (its id), or adding one (null). */
    val editing: String? = null,
    val name: String = "",
    val type: PrintHostType = PrintHostType.ELEGOO_LINK,
    val address: String = "",
    val apiKey: String = "",
    val user: String = "",
    val password: String = "",
    val device: String = "",
    val scanning: Boolean = false,
    val found: List<DiscoveredPrinter> = emptyList(),
    val test: ConnectionTest = ConnectionTest.Idle,
    /** Whether the host grants access when asked (UltiMaker), and how asking went. */
    val pairable: Boolean = false,
    val pairing: ConnectionTest = ConnectionTest.Idle,
) {
    /** The host settings, with only what its type asks for. */
    val host: PrintHostConfig?
        get() = (if (type.needsAddress) address.trim() else USB_ADDRESS).takeIf { it.isNotEmpty() }?.let { address ->
            fun field(field: HostField, value: String) = value.trim().takeIf { field in type.fields && it.isNotEmpty() }
            PrintHostConfig(
                type = type,
                baseUrl = address,
                apiKey = field(HostField.API_KEY, apiKey),
                user = field(HostField.USER, user),
                // Passwords keep their spaces.
                password = password.takeIf { HostField.PASSWORD in type.fields && it.isNotEmpty() },
                device = field(HostField.DEVICE, device) ?: field(HostField.BAUD_RATE, device),
            )
        }

    val canSave: Boolean get() = host != null
}

sealed interface ConnectionTest {
    data object Idle : ConnectionTest

    data object Testing : ConnectionTest

    data class Passed(val description: String) : ConnectionTest

    data class Failed(val message: String) : ConnectionTest
}

sealed interface EditPrinterIntent {
    data object Scan : EditPrinterIntent

    /** Fills the form from a printer found on the network. */
    data class Use(val printer: DiscoveredPrinter) : EditPrinterIntent

    data class SetName(val name: String) : EditPrinterIntent

    data class SetType(val type: PrintHostType) : EditPrinterIntent

    data class SetAddress(val address: String) : EditPrinterIntent

    data class SetApiKey(val apiKey: String) : EditPrinterIntent

    data class SetUser(val user: String) : EditPrinterIntent

    data class SetPassword(val password: String) : EditPrinterIntent

    data class SetDevice(val device: String) : EditPrinterIntent

    /** Asks the printer for access, to be allowed on its screen. */
    data object RequestAccess : EditPrinterIntent

    data object Test : EditPrinterIntent

    data object Save : EditPrinterIntent

    data object Remove : EditPrinterIntent
}

sealed interface EditPrinterEvent {
    data object Done : EditPrinterEvent

    data object Removed : EditPrinterEvent
}

/** Adding a printer (found on the network or by address), or changing or removing one. */
@HiltViewModel
class EditPrinterViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: PrinterRepository,
    private val discovery: PrinterDiscovery,
    private val testHost: TestPrintHostUseCase,
    private val hosts: PrintHostClientFactory,
) : ViewModel() {
    private val editingId: String? = savedStateHandle.get<String>(DEVICES_PRINTER_ARG)?.takeIf { it.isNotEmpty() }
    private val _state = MutableStateFlow(EditPrinterUiState(editing = editingId))
    val state: StateFlow<EditPrinterUiState> = _state.asStateFlow()

    private val _events = Channel<EditPrinterEvent>(Channel.BUFFERED)
    val events: Flow<EditPrinterEvent> = _events.receiveAsFlow()

    private var scanJob: Job? = null

    init {
        if (editingId != null) {
            viewModelScope.launch {
                repository.printers.first().firstOrNull { it.id == editingId }?.let { printer ->
                    _state.update { it.copy(name = printer.name).withHost(printer.host) }
                    refreshPairable()
                }
            }
        } else {
            scan()
        }
    }

    fun onIntent(intent: EditPrinterIntent) {
        when (intent) {
            EditPrinterIntent.Scan -> scan()
            is EditPrinterIntent.Use -> change { it.copy(name = intent.printer.name).withHost(intent.printer.host) }
            is EditPrinterIntent.SetName -> _state.update { it.copy(name = intent.name) }
            is EditPrinterIntent.SetType -> change { it.copy(type = intent.type) }
            is EditPrinterIntent.SetAddress -> change { it.copy(address = intent.address) }
            is EditPrinterIntent.SetApiKey -> change { it.copy(apiKey = intent.apiKey) }
            is EditPrinterIntent.SetUser -> change { it.copy(user = intent.user) }
            is EditPrinterIntent.SetPassword -> change { it.copy(password = intent.password) }
            is EditPrinterIntent.SetDevice -> change { it.copy(device = intent.device) }
            EditPrinterIntent.RequestAccess -> pair()
            EditPrinterIntent.Test -> test()
            EditPrinterIntent.Save -> save()
            EditPrinterIntent.Remove -> editingId?.let { id ->
                viewModelScope.launch {
                    repository.remove(id)
                    _events.send(EditPrinterEvent.Removed)
                }
            }
        }
    }

    /** A change to the connection: an earlier test or request no longer says anything about it. */
    private fun change(transform: (EditPrinterUiState) -> EditPrinterUiState) {
        _state.update { transform(it).copy(test = ConnectionTest.Idle, pairing = ConnectionTest.Idle) }
        refreshPairable()
    }

    private fun refreshPairable() = _state.update { state -> state.copy(pairable = state.host?.let { hosts.pairing(it) } != null) }

    private fun EditPrinterUiState.withHost(host: PrintHostConfig) = copy(
        type = host.type,
        address = host.baseUrl,
        apiKey = host.apiKey.orEmpty(),
        user = host.user.orEmpty(),
        password = host.password.orEmpty(),
        device = host.device.orEmpty(),
    )

    private fun pair() {
        val host = _state.value.host ?: return
        val pairing = hosts.pairing(host) ?: return
        _state.update { it.copy(pairing = ConnectionTest.Testing) }
        viewModelScope.launch {
            val result = pairing.pair()
            _state.update { state ->
                if (state.host != host) return@update state
                result.fold(
                    { granted -> state.withHost(granted).copy(pairing = ConnectionTest.Passed(granted.user.orEmpty()), test = ConnectionTest.Idle) },
                    { e -> state.copy(pairing = ConnectionTest.Failed(e.message ?: e.javaClass.simpleName)) },
                )
            }
        }
    }

    private fun scan() {
        scanJob?.cancel()
        _state.update { it.copy(scanning = true, found = emptyList()) }
        scanJob = viewModelScope.launch {
            val saved = repository.printers.first().map { it.host.baseUrl }.toSet()
            runCatching {
                discovery.discover(SCAN_MILLIS).collect { printer ->
                    if (printer.host.baseUrl !in saved) _state.update { it.copy(found = it.found + printer) }
                }
            }
            _state.update { it.copy(scanning = false) }
        }
    }

    private fun test() {
        val host = _state.value.host ?: return
        _state.update { it.copy(test = ConnectionTest.Testing) }
        viewModelScope.launch {
            val result = testHost(host)
            _state.update { state ->
                if (state.host != host) return@update state
                state.copy(test = result.fold({ ConnectionTest.Passed(it.description) }, { ConnectionTest.Failed(it.message ?: it.javaClass.simpleName) }))
            }
        }
    }

    private fun save() {
        val state = _state.value
        val host = state.host ?: return
        viewModelScope.launch {
            val id = editingId ?: UUID.randomUUID().toString()
            val existing = repository.printers.first().firstOrNull { it.id == id }
            repository.save(SavedPrinter(id, state.name.trim().ifEmpty { host.type.displayName }, host, existing?.preset))
            _events.send(EditPrinterEvent.Done)
        }
    }

    private companion object {
        const val SCAN_MILLIS = 5_000L
    }
}
