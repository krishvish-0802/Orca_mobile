package com.orcamobile.feature.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orcamobile.core.domain.printer.NetworkReach
import com.orcamobile.core.domain.printer.PrinterRepository
import com.orcamobile.core.domain.printer.printerHostName
import com.orcamobile.core.model.PrinterReach
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** A saved printer, its address and how the phone reaches it now. */
data class ReachedPrinter(val name: String, val address: String, val reach: PrinterReach)

data class RemoteAccessUiState(
    /** The phone's home network range to route, e.g. 192.168.1.0/24; null away from Wi-Fi. */
    val localNetwork: String? = null,
    val vpnOn: Boolean = false,
    val printers: List<ReachedPrinter> = emptyList(),
)

/** What the remote access guide shows about this phone: its network, the VPN, the printers' reach. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RemoteAccessViewModel @Inject constructor(
    repository: PrinterRepository,
    networkReach: NetworkReach,
) : ViewModel() {

    private val printers = repository.printers.flatMapLatest { saved ->
        if (saved.isEmpty()) return@flatMapLatest flowOf(emptyList())
        combine(
            saved.map { printer ->
                val reach = printerHostName(printer.host.baseUrl)?.let(networkReach::reach) ?: flowOf(PrinterReach.UNKNOWN)
                reach.map { ReachedPrinter(printer.name, printer.host.baseUrl, it) }
            },
        ) { it.toList() }
    }

    val state: StateFlow<RemoteAccessUiState> = combine(networkReach.localNetwork, networkReach.vpnOn, printers) { local, vpn, reached ->
        RemoteAccessUiState(localNetwork = local, vpnOn = vpn, printers = reached)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RemoteAccessUiState())
}
