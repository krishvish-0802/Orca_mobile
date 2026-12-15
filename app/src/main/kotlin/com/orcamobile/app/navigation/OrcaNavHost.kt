package com.orcamobile.app.navigation

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.orcamobile.app.R
import com.orcamobile.core.designsystem.glass.FloatingBarState
import com.orcamobile.core.designsystem.glass.GlassBackdrop
import com.orcamobile.core.designsystem.glass.GlassTab
import com.orcamobile.core.designsystem.glass.GlassTabBar
import com.orcamobile.core.designsystem.glass.LocalFloatingBar
import com.orcamobile.core.designsystem.glass.LocalFloatingBarInset
import com.orcamobile.core.designsystem.glass.LocalGlassBackdrop
import com.orcamobile.core.designsystem.glass.glassSource
import com.orcamobile.core.designsystem.glass.rememberGlassSource
import com.orcamobile.core.designsystem.icon.OrcaIcons
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.feature.calibration.CalibrationRoute
import com.orcamobile.feature.devices.DEVICES_PRINTER_ARG
import com.orcamobile.feature.devices.EditPrinterRoute
import com.orcamobile.feature.devices.PrinterRoute
import com.orcamobile.feature.devices.PrintersRoute
import com.orcamobile.feature.devices.RemoteAccessRoute
import com.orcamobile.feature.discover.DiscoverRoute
import com.orcamobile.feature.home.HomeRoute
import com.orcamobile.feature.home.about.AboutScreen
import com.orcamobile.feature.prepare.NEW_PLATE
import com.orcamobile.feature.prepare.PREPARE_MODEL_PATH_ARG
import com.orcamobile.feature.prepare.PrepareRoute
import com.orcamobile.feature.prepare.preparePaths
import com.orcamobile.feature.settings.SETTINGS_FOCUS_ARG
import com.orcamobile.feature.settings.SETTINGS_OBJECT_ARG
import com.orcamobile.feature.settings.SETTINGS_PROJECT_ARG
import com.orcamobile.feature.settings.SETTINGS_RANGE_ARG
import com.orcamobile.feature.settings.SETTINGS_SAVE_ARG
import com.orcamobile.feature.settings.SETTINGS_VOLUME_ARG
import com.orcamobile.feature.settings.SettingsPanel
import com.orcamobile.feature.settings.SettingsRoute
import com.orcamobile.feature.setup.SetupRoute

/** The app's screens. Features know nothing of each other; routes are wired here. */
private object Routes {
    const val HOME = "home"
    const val PREPARE = "prepare/{$PREPARE_MODEL_PATH_ARG}"
    const val SETTINGS = "settings"
    const val SETUP = "setup"
    const val PRINTERS = "printers"
    const val PRINTER = "printers/{$DEVICES_PRINTER_ARG}"
    const val ADD_PRINTER = "printers/add"
    const val EDIT_PRINTER = "printers/edit/{$DEVICES_PRINTER_ARG}"
    const val REMOTE_ACCESS = "printers/remote"
    const val CALIBRATION = "calibration"
    const val ABOUT = "about"
    const val DISCOVER_ARG = "link"
    const val DISCOVER = "discover?$DISCOVER_ARG={$DISCOVER_ARG}"

    /** MakerWorld and Printables; with [link], an "Open in …" link to download on arrival. */
    fun discover(link: String? = null) = if (link == null) "discover" else "discover?$DISCOVER_ARG=${Uri.encode(link)}"

    fun printer(id: String) = "printers/${Uri.encode(id)}"

    fun editPrinter(id: String) = "printers/edit/${Uri.encode(id)}"

    /** The settings screen; with the optional arguments, for one object, part or height range. */
    const val SETTINGS_PATTERN = "settings?$SETTINGS_PROJECT_ARG={$SETTINGS_PROJECT_ARG}&$SETTINGS_OBJECT_ARG={$SETTINGS_OBJECT_ARG}" +
        "&$SETTINGS_VOLUME_ARG={$SETTINGS_VOLUME_ARG}&$SETTINGS_RANGE_ARG={$SETTINGS_RANGE_ARG}&$SETTINGS_FOCUS_ARG={$SETTINGS_FOCUS_ARG}&$SETTINGS_SAVE_ARG={$SETTINGS_SAVE_ARG}"

    fun prepare(modelPath: String) = "prepare/${Uri.encode(modelPath)}"

    /** The presets' settings, opened on one of them. */
    fun setting(key: String) = "settings?$SETTINGS_FOCUS_ARG=${Uri.encode(key)}"

    /** The presets' settings with the Presets sheet up, to save the changes. */
    const val SAVE_PRESETS = "settings?$SETTINGS_SAVE_ARG=true"

    fun objectSettings(project: String, objectIndex: Int, volume: Int?, range: Int?) =
        "settings?$SETTINGS_PROJECT_ARG=${Uri.encode(project)}&$SETTINGS_OBJECT_ARG=$objectIndex" +
            "&$SETTINGS_VOLUME_ARG=${volume ?: -1}&$SETTINGS_RANGE_ARG=${range ?: -1}"
}

/** [link]: an "Open in OrcaSlicer" link the app was opened with, handed to Discover once. */
@Composable
fun OrcaNavHost(link: String? = null, onLinkHandled: () -> Unit = {}) {
    val navController = rememberNavController()
    LaunchedEffect(link) {
        if (link != null) {
            navController.navigate(Routes.discover(link)) { tabOptions(navController) }
            onLinkHandled()
        }
    }
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tab = TABS.indexOfFirst { it.route == route }
    val pages = rememberGlassSource()
    // A page holding web views (Discover) is never captured for the tab bar's frost: a web
    // view drawn into a second picture flickers. While one is on screen, even sliding in or
    // out, the bar is tinted instead.
    val visible by navController.visibleEntries.collectAsState()
    // (Home's plate, a GL surface, isn't in the picture, but the bar stands on its frost, which is.)
    val capturable = visible.none { it.destination.route == Routes.DISCOVER }
    val bar = remember { FloatingBarState() }
    val tabBarShown = tab >= 0 && !bar.hidden
    val goToTab: (String) -> Unit = { target -> navController.navigate(target) { tabOptions(navController) } }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalFloatingBarInset provides if (tab >= 0) TAB_BAR_INSET else 0.dp,
            LocalFloatingBar provides bar,
        ) {
    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = Modifier.fillMaxSize().then(if (capturable) Modifier.glassSource(pages) else Modifier),
        // Between tabs, a cross-fade with a slight zoom; into a page, a push from the right
        // with the page behind sliding back a little and dimming, as iOS does.
        enterTransition = { if (initialState.isTab && targetState.isTab) tabIn else pushIn },
        exitTransition = { if (initialState.isTab && targetState.isTab) tabOut else pushOut },
        popEnterTransition = { if (initialState.isTab && targetState.isTab) tabIn else popIn },
        popExitTransition = { if (initialState.isTab && targetState.isTab) tabOut else popOut },
    ) {
        page(Routes.HOME) {
            HomeRoute(
                onOpenModel = { path -> navController.navigate(Routes.prepare(path)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenSetup = { navController.navigate(Routes.SETUP) { launchSingleTop = true } },
                onOpenPrinters = { goToTab(Routes.PRINTERS) },
                onOpenCalibration = { navController.navigate(Routes.CALIBRATION) },
                onOpenDiscover = { goToTab(Routes.discover()) },
                onOpenEmptyPlate = { navController.navigate(Routes.prepare(NEW_PLATE)) },
                onOpenAbout = { navController.navigate(Routes.ABOUT) },
            )
        }
        page(Routes.ABOUT) { AboutScreen(onBack = { navController.popBackStack() }) }
        page(
            Routes.DISCOVER,
            arguments = listOf(navArgument(Routes.DISCOVER_ARG) { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            DiscoverRoute(
                onBack = null,
                onOpenModels = { paths -> navController.navigate(Routes.prepare(preparePaths(paths))) },
                link = entry.arguments?.getString(Routes.DISCOVER_ARG),
            )
        }
        page(Routes.CALIBRATION) {
            CalibrationRoute(
                onBack = { navController.popBackStack() },
                onOpenPlate = { path -> navController.navigate(Routes.prepare(path)) },
                onSavePresets = { navController.navigate(Routes.SAVE_PRESETS) },
            )
        }
        page(Routes.PRINTERS) {
            PrintersRoute(
                onBack = null,
                onOpenPrinter = { id -> navController.navigate(Routes.printer(id)) },
                onAddPrinter = { navController.navigate(Routes.ADD_PRINTER) },
                onOpenRemoteAccess = { navController.navigate(Routes.REMOTE_ACCESS) },
            )
        }
        page(Routes.ADD_PRINTER) {
            EditPrinterRoute(onDone = { navController.popBackStack() })
        }
        page(Routes.EDIT_PRINTER, arguments = listOf(navArgument(DEVICES_PRINTER_ARG) { type = NavType.StringType })) {
            EditPrinterRoute(
                onDone = { navController.popBackStack() },
                // The printer's own page goes with it.
                onRemoved = { navController.popBackStack(Routes.PRINTERS, inclusive = false) },
            )
        }
        page(Routes.PRINTER, arguments = listOf(navArgument(DEVICES_PRINTER_ARG) { type = NavType.StringType })) {
            PrinterRoute(
                onBack = { navController.popBackStack() },
                onEdit = { id -> navController.navigate(Routes.editPrinter(id)) },
                onOpenRemoteAccess = { navController.navigate(Routes.REMOTE_ACCESS) },
            )
        }
        page(Routes.REMOTE_ACCESS) {
            RemoteAccessRoute(onBack = { navController.popBackStack() })
        }
        page(Routes.SETUP) {
            SetupRoute(onFinished = { navController.popBackStack() })
        }
        page(
            route = Routes.PREPARE,
            arguments = listOf(navArgument(PREPARE_MODEL_PATH_ARG) { type = NavType.StringType }),
        ) {
            PrepareRoute(
                onBack = { navController.popBackStack() },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenSetting = { key -> navController.navigate(Routes.setting(key)) },
                onSavePresets = { navController.navigate(Routes.SAVE_PRESETS) },
                onAddPrinter = { navController.navigate(Routes.ADD_PRINTER) },
                onOpenPrinter = { id -> navController.navigate(Routes.printer(id)) },
                onOpenObjectSettings = { project, objectIndex, volume, range ->
                    navController.navigate(Routes.objectSettings(project, objectIndex, volume, range))
                },
                settingsPanel = { shown, onClose -> SettingsPanel(shown = shown, onClose = onClose) },
            )
        }
        page(
            route = Routes.SETTINGS_PATTERN,
            arguments = listOf(
                navArgument(SETTINGS_PROJECT_ARG) {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument(SETTINGS_OBJECT_ARG) {
                    type = NavType.IntType
                    defaultValue = -1
                },
                navArgument(SETTINGS_VOLUME_ARG) {
                    type = NavType.IntType
                    defaultValue = -1
                },
                navArgument(SETTINGS_RANGE_ARG) {
                    type = NavType.IntType
                    defaultValue = -1
                },
                navArgument(SETTINGS_FOCUS_ARG) {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument(SETTINGS_SAVE_ARG) {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) {
            SettingsRoute(onBack = { navController.popBackStack() })
        }
    }
        }
        // The tab bar floats over the tabs' pages, frosting them; it sinks away on other pages.
        AnimatedVisibility(
            visible = tabBarShown,
            enter = slideInVertically(OrcaMotion.bouncy()) { it * 2 } + fadeIn(OrcaMotion.smooth()),
            exit = slideOutVertically(OrcaMotion.smooth()) { it * 2 } + fadeOut(OrcaMotion.smooth()),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp),
        ) {
            val labels = TABS.map { stringResource(it.label) }
            GlassTabBar(
                tabs = TABS.mapIndexed { index, it -> GlassTab(labels[index], it.icon) },
                selected = tab.coerceAtLeast(0),
                onSelect = { index -> if (index != tab) goToTab(TABS[index].target) },
                source = pages.takeIf { capturable },
                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(0.82f),
            )
        }
    }
}

/** A page: drawn on its own backdrop (for its glass to frost), seeded by its route so pages differ a little. */
private fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    GlassBackdrop(Modifier.fillMaxSize(), seed = route.hashCode()) {
        if (route == Routes.DISCOVER) {
            // Its glass floats over web pages, which can't be seen through: tinted panes.
            CompositionLocalProvider(LocalGlassBackdrop provides null) { content(entry) }
        } else {
            content(entry)
        }
    }
}

/** A tab of the floating bar: the route it shows, the one to go to. */
private data class Tab(val route: String, val target: String, @StringRes val label: Int, val icon: ImageVector)

private val TABS = listOf(
    Tab(Routes.HOME, Routes.HOME, R.string.tab_home, Icons.Filled.Home),
    Tab(Routes.DISCOVER, Routes.discover(), R.string.tab_discover, Icons.Filled.Search),
    Tab(Routes.PRINTERS, Routes.PRINTERS, R.string.tab_printers, OrcaIcons.Printer),
)

/** Room left at the bottom of a tab's page for the bar floating over it. */
private val TAB_BAR_INSET = 88.dp

private val NavBackStackEntry.isTab: Boolean get() = TABS.any { it.route == destination.route }

/** Tabs replace each other (each keeping its state), with Home at the root. */
private fun NavOptionsBuilder.tabOptions(navController: NavController) {
    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

private val pushSpring = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 220f, visibilityThreshold = IntOffset.VisibilityThreshold)
private val pushIn: EnterTransition = slideInHorizontally(pushSpring) { it }
private val pushOut: ExitTransition = slideOutHorizontally(pushSpring) { -it / 4 } + fadeOut(OrcaMotion.smooth(), targetAlpha = 0.5f)
private val popIn: EnterTransition = slideInHorizontally(pushSpring) { -it / 4 } + fadeIn(OrcaMotion.smooth(), initialAlpha = 0.5f)
private val popOut: ExitTransition = slideOutHorizontally(pushSpring) { it }
private val tabIn: EnterTransition = fadeIn(OrcaMotion.smooth()) + scaleIn(OrcaMotion.bouncy(), initialScale = 0.96f)
private val tabOut: ExitTransition = fadeOut(OrcaMotion.smooth()) + scaleOut(OrcaMotion.smooth(), targetScale = 1.02f)
