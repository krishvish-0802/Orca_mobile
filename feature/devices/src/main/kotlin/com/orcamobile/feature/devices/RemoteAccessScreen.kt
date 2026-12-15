package com.orcamobile.feature.devices

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.FilledTonalButton
import com.orcamobile.core.designsystem.component.FitColumn
import com.orcamobile.core.designsystem.component.StatusCard
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.model.PrinterReach
import kotlinx.coroutines.launch

/** Tailscale's Android app. */
private const val TAILSCALE_PACKAGE = "com.tailscale.ipn"
private const val TAILSCALE_ADMIN = "https://login.tailscale.com/admin/machines"
private const val GUIDE_PAGES = 4

@Composable
fun RemoteAccessRoute(onBack: () -> Unit, viewModel: RemoteAccessViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RemoteAccessScreen(state, onBack)
}

/**
 * How to reach printers from anywhere: a spare phone at home passes the connection on through
 * Tailscale, a free private network, and this phone joins it. Four pages, one step each.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteAccessScreen(state: RemoteAccessUiState, onBack: () -> Unit) {
    val context = LocalContext.current
    // Tailscale may be installed while the guide is open: looked at again on return.
    var tailscaleInstalled by remember { mutableStateOf(context.hasTailscale()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tailscaleInstalled = context.hasTailscale() }
    val pager = rememberPagerState { GUIDE_PAGES }
    val scope = rememberCoroutineScope()

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(stringResource(R.string.remote_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.devices_back)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                FitColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                    when (page) {
                        0 -> HowItWorks(state)
                        1 -> SparePhone(state.localNetwork, context)
                        2 -> ApproveRoute(context)
                        else -> ThisPhone(state, tailscaleInstalled, context)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, enabled = pager.currentPage > 0) {
                    Text(stringResource(R.string.remote_previous))
                }
                Spacer(Modifier.weight(1f))
                PageDots(count = GUIDE_PAGES, current = pager.currentPage)
                Spacer(Modifier.weight(1f))
                if (pager.currentPage < GUIDE_PAGES - 1) {
                    FilledTonalButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                        Text(stringResource(R.string.remote_next))
                    }
                } else {
                    FilledTonalButton(onClick = onBack) { Text(stringResource(R.string.remote_done)) }
                }
            }
        }
    }
}

@Composable
private fun HowItWorks(state: RemoteAccessUiState) {
    StatusCard(stringResource(R.string.remote_how_title)) {
        Text(stringResource(R.string.remote_how_body))
        Text(stringResource(R.string.remote_how_needs), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    StatusCard(stringResource(R.string.remote_now_title)) {
        Text(
            when {
                state.localNetwork != null -> stringResource(R.string.remote_now_home_network, state.localNetwork)
                else -> stringResource(R.string.remote_now_no_wifi)
            },
        )
        Text(stringResource(if (state.vpnOn) R.string.remote_now_vpn_on else R.string.remote_now_vpn_off), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** On the spare phone at home: Tailscale, routing the home network. */
@Composable
private fun SparePhone(localNetwork: String?, context: Context) {
    StatusCard(stringResource(R.string.remote_spare_title)) {
        Step(1, stringResource(R.string.remote_spare_install))
        Step(2, stringResource(R.string.remote_spare_sign_in))
        Step(3, stringResource(R.string.remote_spare_route, localNetwork ?: stringResource(R.string.remote_spare_route_unknown)))
        if (localNetwork != null) {
            TextButton(onClick = { context.copy(localNetwork) }) { Text(stringResource(R.string.remote_copy, localNetwork)) }
        }
        Step(4, stringResource(R.string.remote_spare_keep_on))
    }
    StatusCard(stringResource(R.string.remote_fixed_title)) {
        Text(stringResource(R.string.remote_fixed_body))
    }
}

/** In Tailscale's admin console: approving the spare phone's route. */
@Composable
private fun ApproveRoute(context: Context) {
    StatusCard(stringResource(R.string.remote_approve_title)) {
        Step(1, stringResource(R.string.remote_approve_open))
        Step(2, stringResource(R.string.remote_approve_edit))
        Step(3, stringResource(R.string.remote_approve_save))
        TextButton(onClick = { context.open(TAILSCALE_ADMIN) }) { Text(stringResource(R.string.remote_approve_button)) }
    }
}

/** On this phone: Tailscale on, and how each printer is reached now. */
@Composable
private fun ThisPhone(state: RemoteAccessUiState, tailscaleInstalled: Boolean, context: Context) {
    StatusCard(stringResource(R.string.remote_this_title)) {
        Step(1, stringResource(R.string.remote_this_install))
        Step(2, stringResource(R.string.remote_this_sign_in))
        Step(3, stringResource(R.string.remote_this_on))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tailscaleInstalled) {
                FilledTonalButton(onClick = { context.openTailscale() }) { Text(stringResource(R.string.remote_open_tailscale)) }
            } else {
                FilledTonalButton(onClick = { context.getTailscale() }) { Text(stringResource(R.string.remote_get_tailscale)) }
            }
        }
        Text(stringResource(if (state.vpnOn) R.string.remote_now_vpn_on else R.string.remote_now_vpn_off), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (state.printers.isNotEmpty()) {
        StatusCard(stringResource(R.string.remote_printers_title)) {
            for (printer in state.printers) {
                Column {
                    Text(printer.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${printer.address} · ${stringResource(reachLabel(printer.reach))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(stringResource(R.string.remote_printers_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun reachLabel(reach: PrinterReach): Int = when (reach) {
    PrinterReach.HOME -> R.string.remote_reach_home
    PrinterReach.REMOTE -> R.string.remote_reach_remote
    PrinterReach.AWAY -> R.string.remote_reach_away
    PrinterReach.UNKNOWN -> R.string.remote_reach_unknown
}

@Composable
private fun Step(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("$number", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(text, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun PageDots(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { index ->
            val colour = if (index == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            Box(Modifier.size(if (index == current) 8.dp else 6.dp).background(colour, CircleShape))
        }
    }
}

private fun Context.hasTailscale(): Boolean = packageManager.getLaunchIntentForPackage(TAILSCALE_PACKAGE) != null

private fun Context.openTailscale() {
    packageManager.getLaunchIntentForPackage(TAILSCALE_PACKAGE)?.let { runCatching { startActivity(it) } }
}

/** Tailscale on Google Play: the store app when there is one, its web page otherwise. */
private fun Context.getTailscale() {
    val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$TAILSCALE_PACKAGE"))
    runCatching { startActivity(store) }.onFailure { open("https://play.google.com/store/apps/details?id=$TAILSCALE_PACKAGE") }
}

private fun Context.open(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(text, text))
}
