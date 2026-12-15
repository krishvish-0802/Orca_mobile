package com.orcamobile.core.printer.http

import com.orcamobile.core.domain.printer.NetworkReach
import com.orcamobile.core.model.PrinterReach
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.net.InetAddress
import javax.inject.Inject
import javax.inject.Singleton

/** [NetworkReach] from the networks [LocalNetworkTracker] follows. */
@Singleton
internal class AndroidNetworkReach @Inject constructor(private val tracker: LocalNetworkTracker) : NetworkReach {

    override fun reach(host: String): Flow<PrinterReach> = tracker.changes
        .map { runCatching { InetAddress.getByName(host) }.getOrNull()?.let { tracker.snapshot().reachOf(it) } ?: PrinterReach.UNKNOWN }
        .distinctUntilChanged()
        // A name is looked up on each change.
        .flowOn(Dispatchers.IO)

    override val localNetwork: Flow<String?> = tracker.changes.map { tracker.snapshot().localRange }.distinctUntilChanged()

    override val vpnOn: Flow<Boolean> = tracker.changes.map { tracker.snapshot().vpnRoutes != null }.distinctUntilChanged()
}
