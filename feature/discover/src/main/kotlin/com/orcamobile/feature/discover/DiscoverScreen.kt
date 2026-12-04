package com.orcamobile.feature.discover

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.ListGroup
import com.orcamobile.core.designsystem.component.ListRow
import com.orcamobile.core.domain.discover.ModelLinks
import java.io.File

/**
 * MakerWorld and Printables, signed in as the user, inside the app. A model
 * they download, or send with an "Open in …" button, opens on the plate.
 * [link] is such a link from another app, to download on arrival.
 */
@Composable
fun DiscoverRoute(
    onBack: () -> Unit,
    onOpenModel: (path: String) -> Unit,
    link: String? = null,
    viewModel: DiscoverViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val progress = remember { mutableStateMapOf<ModelSite, Int>() }
    var canGoBack by remember { mutableStateOf(false) }
    val browsers = remember {
        ModelSite.entries.associateWith { site ->
            SiteBrowser(context, viewModel::onIntent) { percent, back ->
                progress[site] = percent
                if (site == viewModel.state.value.site) canGoBack = back
            }.also { browser ->
                val saved = viewModel.savedPages[site]
                if (saved == null || browser.view.restoreState(saved) == null) browser.view.loadUrl(site.home)
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            for ((site, browser) in browsers) {
                viewModel.savedPages[site] = Bundle().also { browser.view.saveState(it) }
                browser.view.destroy()
            }
            CookieManager.getInstance().flush()
        }
    }
    val current = browsers.getValue(state.site)
    LaunchedEffect(state.site) { canGoBack = current.view.canGoBack() }
    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        val file = ModelLinks.fileUrl(link)
        viewModel.onIntent(if (file == null) DiscoverIntent.UnreadableLink else DiscoverIntent.Download(current.session(file, null, null)))
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is DiscoverEvent.OpenModel -> onOpenModel(event.path)
                is DiscoverEvent.FetchInPage -> browsers.getValue(viewModel.state.value.site).fetchInPage(event.url, event.name)
            }
        }
    }
    BackHandler(enabled = canGoBack) { current.view.goBack() }

    DiscoverScreen(
        state = state,
        progress = progress[state.site] ?: 100,
        onIntent = viewModel::onIntent,
        onBack = onBack,
        onReload = { current.view.reload() },
        onHome = { current.view.loadUrl(state.site.home) },
        onOpenInBrowser = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current.view.url ?: state.site.home))) }
        },
        page = { modifier -> AndroidView(factory = { current.view.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = modifier) },
        pageKey = state.site,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    progress: Int,
    onIntent: (DiscoverIntent) -> Unit,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onHome: () -> Unit,
    onOpenInBrowser: () -> Unit,
    page: @Composable (Modifier) -> Unit,
    pageKey: Any,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        val error = state.error ?: return@LaunchedEffect
        snackbar.showSnackbar(error)
        onIntent(DiscoverIntent.DismissError)
    }
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    SingleChoiceSegmentedButtonRow {
                        ModelSite.entries.forEachIndexed { index, site ->
                            SegmentedButton(
                                selected = state.site == site,
                                onClick = { onIntent(DiscoverIntent.SelectSite(site)) },
                                shape = SegmentedButtonDefaults.itemShape(index, ModelSite.entries.size),
                                icon = {},
                            ) { Text(stringResource(site.label), maxLines = 1) }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.discover_back))
                    }
                },
                actions = {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.discover_more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.discover_reload)) }, onClick = { menu = false; onReload() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.discover_home)) }, onClick = { menu = false; onHome() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.discover_open_in_browser)) }, onClick = { menu = false; onOpenInBrowser() })
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (progress in 0..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                key(pageKey) { page(Modifier.fillMaxSize()) }
            }
            state.download?.let { DownloadBar(it) { onIntent(DiscoverIntent.Cancel) } }
        }
    }
    state.choice?.let { choice ->
        ModalBottomSheet(onDismissRequest = { onIntent(DiscoverIntent.DismissChoice) }) {
            Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
                Text(stringResource(R.string.discover_choose_title, choice.name), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.discover_choose_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                LazyColumn {
                    item {
                        ListGroup(items = choice.files) { path ->
                            ListRow(title = File(path).name, onClick = { onIntent(DiscoverIntent.Choose(path)) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadBar(download: DownloadProgress, onCancel: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.discover_downloading, download.label),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                TextButton(onClick = onCancel) { Text(stringResource(R.string.discover_cancel)) }
            }
            val fraction = download.fraction
            if (fraction != null) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
