package com.orcamobile.feature.discover

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.CenteredTabs
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.designsystem.glass.LocalFloatingBar
import com.orcamobile.core.designsystem.glass.LocalFloatingBarInset
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.core.domain.discover.ModelFiles
import com.orcamobile.core.domain.discover.ModelLinks
import kotlinx.coroutines.delay

/** What the page shows now, per site: load progress, back history, address. */
private data class PageState(val progress: Int = 100, val canGoBack: Boolean = false, val url: String? = null)

/**
 * MakerWorld and Printables, signed in as the user, inside the app. Models they
 * download, or send with an "Open in …" button, collect in a tray and open
 * together on the plate. [link] is such a link from another app.
 */
@Composable
fun DiscoverRoute(
    /** Null where Discover is a tab (nothing to go back to). */
    onBack: (() -> Unit)?,
    onOpenModels: (paths: List<String>) -> Unit,
    link: String? = null,
    viewModel: DiscoverViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pages = remember { mutableStateMapOf<ModelSite, PageState>() }
    val browsers = remember {
        ModelSite.entries.associateWith { site ->
            SiteBrowser(
                context,
                viewModel::onIntent,
                onPage = { percent, back, url -> pages[site] = PageState(percent, back, url) },
                onConsentStuck = { viewModel.onIntent(DiscoverIntent.ConsentStuck(site)) },
            ).also { it.start(site.home, viewModel.savedPages[site]) }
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
    val page = pages[state.site] ?: PageState()
    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        val file = ModelLinks.fileUrl(link)
        viewModel.onIntent(if (file == null) DiscoverIntent.UnreadableLink else DiscoverIntent.Download(current.session(file, null, null)))
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val browser = browsers.getValue(viewModel.state.value.site)
            when (event) {
                is DiscoverEvent.OpenModels -> onOpenModels(event.paths)
                is DiscoverEvent.AnswerConsent -> browsers.getValue(event.site).answerConsent(event.accept)
                is DiscoverEvent.FetchInPage -> browser.fetchInPage(event.url, event.name)
                is DiscoverEvent.AskPage -> browser.fetchText(event.url) { viewModel.onIntent(DiscoverIntent.ProfilesAnswered(event.origin, it)) }
                is DiscoverEvent.FetchProfileFile -> browser.fetchText(event.url) { answer ->
                    val file = answer.getOrNull()?.let(MakerWorld::profileFile)
                    viewModel.onIntent(
                        when {
                            file != null -> DiscoverIntent.Download(
                                browser.session(file.first, file.second?.let { "attachment; filename=\"${ModelFiles.clean(it) ?: it}\"" }, null),
                            )
                            answer.isFailure -> DiscoverIntent.PageFetchFailed("MakerWorld didn't give the 3MF (${answer.exceptionOrNull()?.message}).")
                            else -> DiscoverIntent.PageFetchFailed(
                                MakerWorld.error(answer.getOrThrow())?.let { "MakerWorld: $it" } ?: "MakerWorld didn't give the 3MF for ${event.title}.",
                            )
                        },
                    )
                }
            }
        }
    }
    BackHandler(enabled = page.canGoBack) { current.view.goBack() }
    var report by remember { mutableStateOf<String?>(null) }
    report?.let { text ->
        ReportDialog(text, onDismiss = { report = null }) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            runCatching { context.startActivity(Intent.createChooser(send, null)) }
        }
    }

    DiscoverScreen(
        state = state,
        progress = page.progress,
        model = if (state.site == ModelSite.MAKERWORLD) MakerWorld.model(page.url) else null,
        onIntent = viewModel::onIntent,
        onBack = onBack,
        onReload = { current.view.reload() },
        onHome = { current.view.loadUrl(state.site.home) },
        onOpenInBrowser = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current.view.url ?: state.site.home))) }
        },
        onReport = { current.report { report = it } },
        pageView = { current.view },
    ) { modifier ->
        // Both sites stay laid out at full size, the other one hidden, so neither
        // is ever a page of no size, and each keeps its place.
        Box(modifier) {
            for ((site, browser) in browsers) {
                // The one shown on top, so touches only ever go to it.
                AndroidView(
                    factory = { browser.view.also { (it.parent as? ViewGroup)?.removeView(it) } },
                    update = { it.visibility = if (site == state.site) View.VISIBLE else View.INVISIBLE },
                    modifier = Modifier.fillMaxSize().zIndex(if (site == state.site) 1f else 0f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    progress: Int,
    /** The MakerWorld model shown, as (origin, id): offers its print profiles' 3MFs. */
    model: Pair<String, Long>?,
    onIntent: (DiscoverIntent) -> Unit,
    onBack: (() -> Unit)?,
    onReload: () -> Unit,
    onHome: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onReport: () -> Unit,
    /** The web view shown: pictured, blurred, behind the bars. */
    pageView: () -> View? = { null },
    pages: @Composable (Modifier) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        val error = state.error ?: return@LaunchedEffect
        snackbar.showSnackbar(error)
        onIntent(DiscoverIntent.DismissError)
    }
    var menu by remember { mutableStateOf(false) }
    // Full screen: the bars fold away a moment after a site is chosen (or shown), leaving a
    // small pill at the bottom, as Safari does; a tap on it brings them back.
    var expanded by rememberSaveable { mutableStateOf(true) }
    val bar = LocalFloatingBar.current
    LaunchedEffect(expanded, state.site, menu) {
        if (expanded && !menu) {
            delay(COLLAPSE_MILLIS)
            expanded = false
        }
    }
    LaunchedEffect(expanded) { bar.hidden = !expanded }
    // A model landing in the tray (downloaded) feels like it.
    val haptics = rememberHaptics()
    var trayCount by remember { mutableIntStateOf(state.tray.size) }
    LaunchedEffect(state.tray.size) {
        if (state.tray.size > trayCount) haptics.success()
        trayCount = state.tray.size
    }
    // Where the page and the bars over it are, for the frost behind the bars.
    var pageBounds by remember { mutableStateOf(Rect.Zero) }
    var topBarBounds by remember { mutableStateOf(Rect.Zero) }
    var bottomBounds by remember { mutableStateOf(Rect.Zero) }
    val margin = with(LocalDensity.current) { 8.dp.toPx() }
    DisposableEffect(bar) { onDispose { bar.hidden = false } }
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            // The page takes the whole screen; the bars float over it.
            Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                if (progress in 0..99 || state.loadingProfiles) {
                    if (state.loadingProfiles) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (state.consent == state.site) ConsentBar(state.site, onIntent)
                Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { pageBounds = it.boundsInRoot() }) {
                    pages(Modifier.fillMaxSize())
                    val bands = listOfNotNull(
                        Rect(0f, 0f, pageBounds.width, topBarBounds.bottom - pageBounds.top).takeIf { it.height > 0f },
                        Rect(0f, bottomBounds.top - margin - pageBounds.top, pageBounds.width, pageBounds.height).takeIf { it.height > 0f && bottomBounds != Rect.Zero },
                    )
                    WebFrost(page = pageView, active = expanded, bands = bands, modifier = Modifier.fillMaxSize())
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = slideInVertically(OrcaMotion.bouncy()) { -it } + fadeIn(OrcaMotion.smooth()),
                exit = slideOutVertically(OrcaMotion.smooth()) { -it } + fadeOut(OrcaMotion.smooth()),
                modifier = Modifier.align(Alignment.TopCenter).onGloballyPositioned { topBarBounds = it.boundsInRoot() },
            ) {
                GlassTopBar(
                    title = {
                        CenteredTabs(
                            titles = ModelSite.entries.map { stringResource(it.label) },
                            selected = ModelSite.entries.indexOf(state.site),
                            onSelect = { onIntent(DiscoverIntent.SelectSite(ModelSite.entries[it])) },
                        )
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.discover_back))
                            }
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
                            DropdownMenuItem(text = { Text(stringResource(R.string.discover_report)) }, onClick = { menu = false; onReport() })
                        }
                    },
                )
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onGloballyPositioned { bottomBounds = it.boundsInRoot() }
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = if (expanded) LocalFloatingBarInset.current else 8.dp)
                    .animateContentSize(OrcaMotion.smooth()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // On a model's page: its print profiles (3MF).
                if (model != null) {
                    PrimaryPillButton(
                        text = stringResource(R.string.discover_3mf),
                        onClick = { if (!state.loadingProfiles) onIntent(DiscoverIntent.FindProfiles(model.first, model.second)) },
                        icon = Icons.Filled.Add,
                    )
                }
                state.download?.let { DownloadBar(it) { onIntent(DiscoverIntent.Cancel) } }
                if (state.tray.isNotEmpty()) TrayBar(state, onIntent)
                AnimatedVisibility(
                    visible = !expanded,
                    enter = scaleIn(OrcaMotion.bouncy(), initialScale = 0.6f) + fadeIn(OrcaMotion.smooth()),
                    exit = scaleOut(OrcaMotion.smooth(), targetScale = 0.6f) + fadeOut(OrcaMotion.snappy()),
                ) {
                    // The folded bars: which site, and a tap to bring the bars back.
                    GlassSurface(shape = OctagonShape, onClick = { expanded = true }) {
                        Row(
                            Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                stringResource(state.site.label),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
    if (state.trayShown) TraySheet(state, onIntent)
    state.profiles?.let { ProfileSheet(it, onIntent) }
}

/** The models downloaded so far: how many are ticked, and the way to the plate. */
@Composable
private fun TrayBar(state: DiscoverUiState, onIntent: (DiscoverIntent) -> Unit) {
    GlassSurface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier
                .clickable { onIntent(DiscoverIntent.ShowTray(true)) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    pluralStringResource(R.plurals.discover_tray_count, state.tray.size, state.tray.size),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    state.tray.joinToString { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PrimaryPillButton(
                text = pluralStringResource(R.plurals.discover_open_on_plate, state.selected.size, state.selected.size),
                onClick = { onIntent(DiscoverIntent.OpenOnPlate) },
                enabled = state.selected.isNotEmpty(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TraySheet(state: DiscoverUiState, onIntent: (DiscoverIntent) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = { onIntent(DiscoverIntent.ShowTray(false)) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.discover_tray_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.discover_tray_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                items(state.tray, key = { it.path }) { model ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { onIntent(DiscoverIntent.ToggleModel(model.path)) },
                    ) {
                        Checkbox(checked = model.selected, onCheckedChange = { onIntent(DiscoverIntent.ToggleModel(model.path)) })
                        Text(model.name, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { onIntent(DiscoverIntent.RemoveModel(model.path)) }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.discover_remove))
                        }
                    }
                }
            }
            PrimaryPillButton(
                text = pluralStringResource(R.plurals.discover_open_on_plate, state.selected.size, state.selected.size),
                onClick = { onIntent(DiscoverIntent.OpenOnPlate) },
                enabled = state.selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSheet(choice: ProfileChoice, onIntent: (DiscoverIntent) -> Unit) {
    ModalBottomSheet(onDismissRequest = { onIntent(DiscoverIntent.DismissProfiles) }) {
        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.discover_profiles_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.discover_profiles_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(choice.profiles, key = { it.id }) { profile ->
                    Text(
                        profile.title,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onIntent(DiscoverIntent.ChooseProfile(profile)) }.padding(vertical = 14.dp),
                    )
                }
            }
        }
    }
}

/**
 * The site's cookie question, asked here: its own box came out unseen while
 * its dark layer took every tap.
 */
@Composable
private fun ConsentBar(site: ModelSite, onIntent: (DiscoverIntent) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(stringResource(R.string.discover_consent_title, stringResource(site.label)), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.discover_consent_hint), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                TonalPillButton(stringResource(R.string.discover_consent_reject), onClick = { onIntent(DiscoverIntent.AnswerConsent(false)) })
                TextButton(onClick = { onIntent(DiscoverIntent.AnswerConsent(true)) }) { Text(stringResource(R.string.discover_consent_accept)) }
            }
        }
    }
}

/** The page report, to read and send. */
@Composable
private fun ReportDialog(text: String, onDismiss: () -> Unit, onShare: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.discover_report)) },
        text = {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onShare) { Text(stringResource(R.string.discover_report_share)) } },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(text)); onDismiss() }) { Text(stringResource(R.string.discover_report_copy)) }
        },
    )
}

@Composable
private fun DownloadBar(download: DownloadProgress, onCancel: () -> Unit) {
    GlassSurface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.discover_downloading, download.label),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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

/** How long the bars stay out before folding away, when untouched. */
private const val COLLAPSE_MILLIS = 3_000L
