package com.orcamobile.feature.prepare

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orcamobile.core.designsystem.component.Button
import com.orcamobile.core.designsystem.component.CenteredScrollRow
import com.orcamobile.core.designsystem.component.ChoiceSheet
import com.orcamobile.core.designsystem.component.DropdownField
import com.orcamobile.core.designsystem.component.EdgePanel
import com.orcamobile.core.designsystem.component.FilledTonalButton
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.StatusCard
import com.orcamobile.core.designsystem.component.Switch
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.designsystem.component.UnsavedChangesDialog
import com.orcamobile.core.designsystem.component.rememberAskForNotifications
import com.orcamobile.core.designsystem.glass.GlassIconButton
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.core.designsystem.glass.LocalGlassBackdrop
import com.orcamobile.core.designsystem.glass.ProgressiveFrost
import com.orcamobile.core.designsystem.glass.bleed
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.glass.glassSource
import com.orcamobile.core.designsystem.glass.rememberGlassSource
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.icon.OrcaIcons
import com.orcamobile.core.designsystem.layout.PlateSplit
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.core.domain.presets.UnsavedChoice
import com.orcamobile.core.domain.printer.FilamentMatching
import com.orcamobile.core.model.BuildPlateSide
import com.orcamobile.core.model.FilamentSlotState
import com.orcamobile.core.model.PresetChoices
import com.orcamobile.core.model.PresetKind
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.model.ProjectPresets
import com.orcamobile.core.model.SimplifyTarget
import com.orcamobile.core.model.SliceStatistics
import com.orcamobile.core.model.ToolpathColoring
import com.orcamobile.core.model.VolumeKind
import com.orcamobile.core.viewport.BrimEarsView
import com.orcamobile.core.viewport.HandleMode
import com.orcamobile.core.viewport.PlateViewport
import com.orcamobile.core.viewport.WheelSlot
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PrepareRoute(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    /** The settings, opened on one of them (its key): a message's "Go to the setting". */
    onOpenSetting: (String) -> Unit = { onOpenSettings() },
    /** The settings of an object (project id, object), or of one of its parts or height ranges. */
    onOpenObjectSettings: (project: String, objectIndex: Int, volume: Int?, range: Int?) -> Unit = { _, _, _, _ -> },
    /** The settings with the Presets sheet up, to save the changes before leaving. */
    onSavePresets: () -> Unit = onOpenSettings,
    onAddPrinter: () -> Unit = {},
    /** A printer's page (its id): to watch the print sent. */
    onOpenPrinter: (String) -> Unit = {},
    /**
     * The settings as a panel over the plate ([shown], and how to close it): the
     * settings button opens it, as does a swipe from the left edge. Without one
     * the button calls [onOpenSettings].
     */
    settingsPanel: (@Composable (shown: Boolean, onClose: () -> Unit) -> Unit)? = null,
    viewModel: PrepareViewModel = hiltViewModel(),
    objectList: ObjectListViewModel = hiltViewModel(),
    cutTool: CutViewModel = hiltViewModel(),
    measureTool: MeasureViewModel = hiltViewModel(),
    layerTool: LayerHeightViewModel = hiltViewModel(),
    earsTool: BrimEarsViewModel = hiltViewModel(),
    embossTool: EmbossViewModel = hiltViewModel(),
    textureTool: TextureViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val list by objectList.state.collectAsStateWithLifecycle()
    // Where to save the project: a new document the desktop opens.
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PROJECT_MIME)) { uri ->
        viewModel.onIntent(if (uri != null) PrepareIntent.SaveProject(uri.toString()) else PrepareIntent.SaveCancelled)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                PrepareEvent.Left -> onBack()
                PrepareEvent.SaveChanges -> onSavePresets()
                is PrepareEvent.AskWhereToSave -> saveAs.launch(event.suggestedName)
                PrepareEvent.AddPrinter -> onAddPrinter()
                is PrepareEvent.OpenPrinter -> onOpenPrinter(event.id)
            }
        }
    }
    val androidContext = LocalContext.current
    val savedText = stringResource(R.string.prepare_project_saved)
    LaunchedEffect(state.saveResult) {
        when (val result = state.saveResult) {
            null -> return@LaunchedEffect
            is SaveResult.Saved -> Toast.makeText(androidContext, result.name?.let { "$savedText: $it" } ?: savedText, Toast.LENGTH_SHORT).show()
            is SaveResult.Failed -> Toast.makeText(androidContext, result.message, Toast.LENGTH_LONG).show()
        }
        viewModel.onIntent(PrepareIntent.DismissSaveResult)
    }
    state.projectPresets?.let { saved -> ProjectPresetsDialog(saved) { use -> viewModel.onIntent(PrepareIntent.UseProjectPresets(use)) } }
    // The back gesture and the arrow both ask first when the presets have unsaved changes.
    BackHandler { viewModel.onIntent(PrepareIntent.Leave) }
    val cut by cutTool.state.collectAsStateWithLifecycle()

    // The cut tool works on the selected object while the Prepare screen has it open.
    val cutTarget = state.project?.id?.let { project ->
        state.selection?.takeIf { state.meshTool == MeshTool.CUT }?.let { project to it }
    }
    LaunchedEffect(cutTarget) {
        val current = cutTool.state.value
        when {
            cutTarget == null -> if (current.active) cutTool.onIntent(CutIntent.Close)
            current.project != cutTarget.first || current.request?.instance != cutTarget.second ->
                cutTool.onIntent(CutIntent.Start(cutTarget.first, cutTarget.second))
        }
    }
    val measure by measureTool.state.collectAsStateWithLifecycle()
    val measuringIn = state.project?.id?.takeIf { state.meshTool == MeshTool.MEASURE }
    LaunchedEffect(measuringIn) {
        val current = measureTool.state.value
        when {
            measuringIn == null -> if (current.active) measureTool.onIntent(MeasureIntent.Close)
            !current.active || current.project != measuringIn -> measureTool.onIntent(MeasureIntent.Open(measuringIn))
        }
    }
    LaunchedEffect(measureTool) {
        measureTool.events.collect { event ->
            when (event) {
                is MeasureEvent.PlateChanged -> viewModel.onIntent(PrepareIntent.ObjectChanged(event.objects))
            }
        }
    }
    // Variable layer height, brim ears and emboss follow the selection while open.
    val layers by layerTool.state.collectAsStateWithLifecycle()
    val ears by earsTool.state.collectAsStateWithLifecycle()
    val emboss by embossTool.state.collectAsStateWithLifecycle()
    val texture by textureTool.state.collectAsStateWithLifecycle()
    val layersFor = state.project?.id?.let { p -> state.selection?.takeIf { state.meshTool == MeshTool.LAYERS }?.let { p to it } }
    LaunchedEffect(layersFor, state.presets) {
        if (layersFor == null) {
            if (layerTool.state.value.active) layerTool.onIntent(LayerHeightIntent.Close)
        } else {
            layerTool.onIntent(LayerHeightIntent.Open(layersFor.first, layersFor.second.objectIndex, state.presets))
        }
    }
    val earsFor = state.project?.id?.let { p -> state.selection?.takeIf { state.meshTool == MeshTool.BRIM_EARS }?.let { p to it } }
    LaunchedEffect(earsFor) {
        if (earsFor == null) {
            if (earsTool.state.value.active) earsTool.onIntent(BrimEarsIntent.Close)
        } else {
            earsTool.onIntent(BrimEarsIntent.Open(earsFor.first, earsFor.second, state.presets))
        }
    }
    val embossIn = state.project?.id?.takeIf { state.meshTool == MeshTool.EMBOSS }
    LaunchedEffect(embossIn) {
        if (embossIn == null) {
            if (embossTool.state.value.active) embossTool.onIntent(EmbossIntent.Close)
        } else {
            embossTool.onIntent(EmbossIntent.Open(embossIn))
            // Opened from the Parts tab's Edit text: that text into the panel.
            state.textToEdit?.let { embossTool.onIntent(EmbossIntent.Edit(it)) }
        }
    }
    LaunchedEffect(layerTool) {
        layerTool.events.collect { viewModel.onIntent(PrepareIntent.ObjectSettingsChanged) }
    }
    LaunchedEffect(earsTool) {
        earsTool.events.collect { viewModel.onIntent(PrepareIntent.ObjectSettingsChanged) }
    }
    // The Paint tool's Texture kind works on the selected object.
    val textureIn = state.project?.id?.let { project ->
        state.selection?.takeIf { state.paint?.kind == com.orcamobile.core.model.PaintKind.TEXTURE }?.let { TextureTarget(project, it.objectIndex) }
    }
    LaunchedEffect(textureIn) {
        if (textureIn == null) {
            if (textureTool.state.value.target != null) textureTool.onIntent(TextureIntent.Close)
        } else {
            textureTool.onIntent(TextureIntent.Open(textureIn))
        }
    }
    // The brush paints the layer the panel has active.
    LaunchedEffect(texture.active, state.paint?.kind) {
        val brush = state.paint
        if (brush?.kind == com.orcamobile.core.model.PaintKind.TEXTURE && brush.textureLayer != texture.active) {
            viewModel.onIntent(PrepareIntent.SetBrush(brush.copy(textureLayer = texture.active)))
        }
    }
    LaunchedEffect(textureTool, state.historyRevision) {
        if (state.historyRevision > 0) textureTool.onIntent(TextureIntent.Reload)
    }
    LaunchedEffect(textureTool) {
        textureTool.events.collect { event ->
            when (event) {
                TextureEvent.Changed -> viewModel.onIntent(PrepareIntent.ObjectSettingsChanged)
                TextureEvent.PaintChanged -> viewModel.onIntent(PrepareIntent.PaintReloaded)
                is TextureEvent.Baked -> viewModel.onIntent(PrepareIntent.TextureBaked(event.objects))
            }
        }
    }
    val texturePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) textureTool.onIntent(TextureIntent.PickedFile(uri.toString()))
    }
    // An undo or redo while the Text tool is open: the text it edits is read again.
    LaunchedEffect(embossTool, state.historyRevision) {
        if (state.historyRevision > 0) embossTool.onIntent(EmbossIntent.ProjectChanged)
    }
    LaunchedEffect(embossTool) {
        embossTool.events.collect { event ->
            when (event) {
                is EmbossEvent.PlateChanged -> viewModel.onIntent(PrepareIntent.ObjectChanged(event.objects))
            }
        }
    }
    val svgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) embossTool.onIntent(EmbossIntent.PickedSvg(uri.toString(), uri.lastPathSegment?.substringAfterLast('/')))
    }
    LaunchedEffect(cutTool) {
        cutTool.events.collect { event ->
            when (event) {
                is CutEvent.Cut -> viewModel.onIntent(PrepareIntent.Cut(event.objects, event.pieces))
            }
        }
    }

    // The object list follows the selected object; its changes reach the plate.
    val context = state.project?.let { project ->
        state.selection?.let { selection ->
            ObjectListContext(
                project = project.id,
                objectIndex = selection.objectIndex,
                presets = state.presets,
                bedSizeMm = state.bed?.outline?.let { outline ->
                    maxOf(outline.maxOf { it.first } - outline.minOf { it.first }, outline.maxOf { it.second } - outline.minOf { it.second })
                } ?: 220.0,
                editable = state.plateEditable,
                revision = state.plateRevision,
            )
        }
    }
    LaunchedEffect(context) { objectList.onIntent(ObjectListIntent.Show(context)) }
    // Back from an object's settings: read them again.
    LifecycleResumeEffect(objectList) {
        objectList.onIntent(ObjectListIntent.Refresh)
        onPauseOrDispose { }
    }
    LaunchedEffect(objectList) {
        objectList.events.collect { event ->
            when (event) {
                is ObjectListEvent.PlateChanged -> viewModel.onIntent(PrepareIntent.ObjectChanged(event.objects))
                ObjectListEvent.SettingsChanged -> viewModel.onIntent(PrepareIntent.ObjectSettingsChanged)
            }
        }
    }
    // Any document type: model files have no reliable MIME type.
    var pickingFor by rememberSaveable { mutableStateOf<VolumeKind?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = pickingFor
        pickingFor = null
        if (uri != null && kind != null) objectList.onIntent(ObjectListIntent.AddFile(kind, uri.toString()))
    }

    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val openSettings: () -> Unit = if (settingsPanel != null) {
        { settingsOpen = true }
    } else {
        onOpenSettings
    }
    val screen: @Composable (Boolean) -> Unit = { covered ->
        PrepareScreen(
            state = state,
            list = list,
            onIntent = { intent ->
                viewModel.onIntent(intent)
                // A drag or twist on the plate may have moved a volume: the list shows where it is now.
                if (intent == PrepareIntent.PlateEdited) objectList.onIntent(ObjectListIntent.Refresh)
            },
            onListIntent = objectList::onIntent,
            tools = ObjectToolsUi(
                layers = layers,
                onLayers = layerTool::onIntent,
                ears = ears,
                onEars = earsTool::onIntent,
                emboss = emboss,
                onEmboss = embossTool::onIntent,
                onPickSvg = { svgPicker.launch(arrayOf("image/svg+xml", "*/*")) },
                texture = texture,
                onTexture = textureTool::onIntent,
                onPickTexture = { texturePicker.launch(arrayOf("image/*")) },
            ),
            measure = measure,
            onMeasureIntent = { intent ->
                measureTool.onIntent(intent)
                if (intent == MeasureIntent.Close) viewModel.onIntent(PrepareIntent.CloseMeshTool)
            },
            cut = cut,
            onCutIntent = { intent ->
                cutTool.onIntent(intent)
                if (intent == CutIntent.Close) viewModel.onIntent(PrepareIntent.CloseMeshTool)
            },
            onPickFile = { kind ->
                pickingFor = kind
                picker.launch(arrayOf("*/*"))
            },
            onOpenObjectSettings = { volume, range ->
                val project = state.project ?: return@PrepareScreen
                val selection = state.selection ?: return@PrepareScreen
                onOpenObjectSettings(project.id.value, selection.objectIndex, volume, range)
            },
            onBack = { viewModel.onIntent(PrepareIntent.Leave) },
            onOpenSettings = openSettings,
            onOpenSetting = onOpenSetting,
            plateCovered = covered,
        )
    }
    if (settingsPanel != null) {
        EdgePanel(
            open = settingsOpen,
            onOpenChange = { settingsOpen = it },
            gripDescription = stringResource(R.string.prepare_settings_panel),
            panel = { settingsPanel(settingsOpen) { settingsOpen = false } },
            content = screen,
        )
    } else {
        screen(false)
    }
    state.leaving?.let { prompt -> LeaveDialog(prompt) { viewModel.onIntent(PrepareIntent.ConfirmLeave(it)) } }
}

/** Saving the project, as the desktop's File menu. */
@Composable
private fun ProjectMenu(state: PrepareUiState, onIntent: (PrepareIntent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.prepare_project_menu))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (state.plates.size > 1) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prepare_slice_all)) },
                    enabled = state.platesToSlice.isNotEmpty() && state.canSwitchPlate && state.slice !is SliceUiState.Running,
                    onClick = {
                        open = false
                        onIntent(PrepareIntent.SliceAll)
                    },
                )
                HorizontalDivider()
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.prepare_project_save)) },
                enabled = state.project != null && !state.saving,
                onClick = {
                    open = false
                    onIntent(PrepareIntent.SaveProject())
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.prepare_project_save_as)) },
                enabled = state.project != null && !state.saving,
                onClick = {
                    open = false
                    onIntent(PrepareIntent.SaveProjectAs)
                },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.prepare_dark_build_area)) },
                trailingIcon = { Switch(checked = state.darkBuildArea, onCheckedChange = null) },
                onClick = {
                    haptics.select()
                    onIntent(PrepareIntent.SetDarkBuildArea(!state.darkBuildArea))
                },
            )
        }
    }
}

/** A project file's presets and settings, offered on opening it. */
@Composable
private fun ProjectPresetsDialog(saved: ProjectPresets, onAnswer: (Boolean) -> Unit) {
    val selection = saved.selection ?: return
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(stringResource(R.string.prepare_project_presets_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        R.string.prepare_project_presets_body,
                        selection.printer,
                        selection.process,
                        selection.filaments.distinct().joinToString(),
                    ),
                )
                if (saved.changes.isNotEmpty()) {
                    Text(pluralStringResource(R.plurals.prepare_project_presets_changes, saved.changes.size, saved.changes.size))
                }
                saved.problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.prepare_project_presets_use)) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.prepare_project_presets_keep)) } },
    )
}

/** What the desktop and file pickers take a project as. */
private const val PROJECT_MIME = "model/3mf"

/**
 * Leaving with unsaved changes: the plate's edits will be lost; settings
 * changes can be kept, discarded, or saved as presets first. Stay goes back.
 */
@Composable
private fun LeaveDialog(prompt: LeavePrompt, onChoice: (LeaveChoice?) -> Unit) {
    val settings = prompt.settingsChanges
    AlertDialog(
        onDismissRequest = { onChoice(null) },
        title = { Text(stringResource(if (settings > 0) R.string.prepare_leave_title else R.string.prepare_leave_plate_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (prompt.plateChanged) Text(stringResource(R.string.prepare_leave_plate_body))
                when (prompt.slice) {
                    LeftSlice.DONE -> Text(stringResource(R.string.prepare_leave_sliced_body))
                    LeftSlice.RUNNING -> Text(stringResource(R.string.prepare_leave_slicing_body))
                    null -> Unit
                }
                if (settings > 0) Text(pluralStringResource(R.plurals.prepare_leave_body, settings, settings))
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (prompt.plateChanged) {
                    TextButton(onClick = { onChoice(LeaveChoice.SAVE_PROJECT) }) { Text(stringResource(R.string.prepare_leave_save_project)) }
                }
                if (settings > 0) {
                    TextButton(onClick = { onChoice(LeaveChoice.SAVE) }) { Text(stringResource(R.string.prepare_leave_save)) }
                    TextButton(onClick = { onChoice(LeaveChoice.KEEP) }) { Text(stringResource(R.string.prepare_leave_keep)) }
                    TextButton(onClick = { onChoice(LeaveChoice.DISCARD) }) { Text(stringResource(R.string.prepare_leave_discard)) }
                } else {
                    // Nothing to save when only the slice would go.
                    val leave = if (prompt.plateChanged) R.string.prepare_leave_go else R.string.prepare_leave
                    TextButton(onClick = { onChoice(LeaveChoice.KEEP) }) { Text(stringResource(leave)) }
                }
                TextButton(onClick = { onChoice(null) }) { Text(stringResource(R.string.prepare_leave_stay)) }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrepareScreen(
    state: PrepareUiState,
    onIntent: (PrepareIntent) -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSetting: (String) -> Unit = { onOpenSettings() },
    list: ObjectListUiState = ObjectListUiState(),
    onListIntent: (ObjectListIntent) -> Unit = {},
    cut: CutUiState = CutUiState(),
    onCutIntent: (CutIntent) -> Unit = {},
    measure: MeasureUiState = MeasureUiState(),
    onMeasureIntent: (MeasureIntent) -> Unit = {},
    tools: ObjectToolsUi = ObjectToolsUi(),
    onPickFile: (VolumeKind) -> Unit = {},
    /** The selected object's settings, or one of its parts' ([volume]) or height ranges' ([range]). */
    onOpenObjectSettings: (volume: Int?, range: Int?) -> Unit = { _, _ -> },
    /** Something (the settings panel) covers the plate: it shows a still of it, which can be blurred. */
    plateCovered: Boolean = false,
) {
    // A GL surface can't be blurred: a still of it goes on top while covered.
    PrepareFeel(state)
    var sliceDetails by rememberSaveable { mutableStateOf(false) }
    var dockOpen by rememberSaveable { mutableStateOf(false) }
    // What prints it (set once, changed rarely): in a sheet, off the dock.
    var presetsOpen by rememberSaveable { mutableStateOf(false) }
    // The plate's turning and sizing wheels show in the dock, off the plate.
    val wheelSlot = remember { WheelSlot() }
    var sending by rememberSaveable { mutableStateOf(false) }
    var stillRequest by remember { mutableIntStateOf(0) }
    // The plate's frost (under the dock, fading in above it): a picture of the plate, taken
    // anew whenever the view or the plate may have changed.
    var frostRequest by remember { mutableIntStateOf(0) }
    var frost by remember { mutableStateOf<ImageBitmap?>(null) }
    var plateStill by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(plateCovered) {
        if (plateCovered) stillRequest++ else plateStill = null
    }
    // The glass here sees the plate's frost (the plate itself, a GL surface, can't be seen
    // through): over the frost it bends that; over the clear plate it's a tinted pane.
    val plateGlass = rememberGlassSource()
    CompositionLocalProvider(LocalGlassBackdrop provides plateGlass) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = {
                    Text(
                        state.project?.objects?.firstOrNull()?.name ?: stringResource(R.string.prepare_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                // Back and the print settings at the left (the settings panel opens from that side),
                // slicing's next step and the menu at the right: the sides weigh about the same.
                navigationIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.prepare_back))
                        }
                        IconButton(onClick = onOpenSettings) {
                            BadgedBox(badge = { if (state.changedSettings > 0) Badge { Text(state.changedSettings.toString()) } }) {
                                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.prepare_settings))
                            }
                        }
                    }
                },
                actions = {
                    // Slicing's next step at the top right: slice, cancel (with its progress), send.
                    if (state.project != null) {
                        // The button (44 dp) sits 4 dp in from the cluster's edge on every side, as it
                        // does above and below (the cluster pads 2 dp round 48 dp icon buttons), so its
                        // octagon runs parallel to the cluster's.
                        Spacer(Modifier.width(2.dp))
                        SliceAction(state, onIntent, onSend = { sending = true })
                        Spacer(Modifier.width(4.dp))
                    }
                    ProjectMenu(state, onIntent)
                },
            )
        },
    ) { padding ->
        // The plate gets the screen; the dock floats over its bottom, folded to a slim bar
        // (presets at a glance, how slicing went) until pulled up or tapped open.
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        // The screen, shared as everywhere (PlateSplit): upright, the plate centres in the upper
        // half and the dock opens no higher than the middle; on its side, the dock stands at the
        // left (its share), the plate centres in the rest at the right.
        val wide = PlateSplit.wide(maxWidth, maxHeight)
        val topPad = padding.calculateTopPadding()
        val bottomPad = padding.calculateBottomPadding()
        val startPad = padding.calculateStartPadding(layoutDirection)
        val screenWidth = startPad + maxWidth + padding.calculateEndPadding(layoutDirection)
        val screenHeight = topPad + maxHeight + bottomPad
        val sideWidth = screenWidth * (1f - PlateSplit.WIDE) - startPad
        // Upright, the dock and the toolbar riding on it keep to the lower half.
        val dockMax = screenHeight * (1f - PlateSplit.UPRIGHT) - bottomPad - TOOLBAR_ROOM
        val preview = (state.preview as? PreviewUiState.Ready)?.takeIf { state.showingPreview }
        val moves = rememberPreviewMoves(preview?.summary?.id)
        val multiFilament = (preview?.summary?.filamentColors?.size ?: 0) > 1
        if (preview != null) {
            MovePlayback(moves, preview.layers, preview.summary.layerCount) { top ->
                onIntent(PrepareIntent.SetPreviewLayers(preview.layers.first..top))
            }
        }
        // A tool or the preview needs its panel: the dock opens for it.
        // So does a selected object (its handle modes and wheel are there).
        val needsPanel = preview != null || state.meshTool != null || state.paint != null || state.selection != null
        LaunchedEffect(needsPanel) { if (needsPanel) dockOpen = true }
        var peek by remember { mutableIntStateOf(0) }
        var docked by remember { mutableIntStateOf(0) }
        val peekDp = with(LocalDensity.current) { peek.toDp() }
        // What the opened dock covers of the plate's foot (an empty plate's choices rise above it).
        val dockCover = if (wide) 0.dp else with(LocalDensity.current) { (docked - peek).coerceAtLeast(0).toDp() }
        // Upright, what's left on the plate keeps to the upper half, open dock or not.
        val footInset = if (wide) 0.dp else (dockMax + TOOLBAR_ROOM - peekDp).coerceAtLeast(0.dp)
        // The plate reaches under the top bar and under the dock: no edge cuts it off; the
        // dock stands on frost that comes on gradually above it.
        val topBleed = topPad
        val sideBleed = if (wide) sideWidth else 0.dp
        val footBleed = if (wide) 0.dp else peekDp
        val bleedArea = Modifier.fillMaxSize().bleed(top = topBleed, bottom = footBleed, start = sideBleed)
        // The plate's part no menu covers, in the view (which starts at the screen's top, past the
        // start padding): under the top bar, down to the middle (upright) or right of the dock.
        val focus = with(density) {
            val left = if (wide) (screenWidth * (1f - PlateSplit.WIDE)).toPx() else 0f
            val bottom = if (wide) (screenHeight - bottomPad - TOOLBAR_ROOM).toPx() else (screenHeight * PlateSplit.UPRIGHT).toPx()
            Rect(left, topPad.toPx(), screenWidth.toPx(), bottom).translate(-startPad.toPx(), 0f)
        }
        val dark = state.darkBuildArea && isSystemInDarkTheme()
        var plateOrigin by remember { mutableStateOf(Offset.Zero) }
        var dockEdge by remember { mutableFloatStateOf(Float.NaN) }
        var cardEdge by remember { mutableFloatStateOf(Float.NaN) }
        val empty = state.project?.objects?.isEmpty() == true && preview == null && state.plateTask == null
        var toolbarEdge by remember { mutableFloatStateOf(Float.NaN) }
        // The plate's tools, at hand while nothing else has the dock (a tool, painting, the preview).
        val turning = state.selection != null && state.group.isEmpty() && state.plateEditable && state.handleMode != HandleMode.MOVE
        val toolbar = state.project != null && preview == null && state.paint == null && state.meshTool == null && !turning && !empty
        LaunchedEffect(state.plateRevision, state.bed, state.selection, preview?.layers, preview?.summary?.id, dark, wide, focus, state.project?.objects?.size) {
            delay(FROST_SETTLE_MILLIS)
            frostRequest++
        }
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().padding(bottom = footBleed, start = sideBleed).onGloballyPositioned { plateOrigin = it.positionInRoot() }) {
                PlateViewport(
                    bed = state.bed,
                    project = state.project?.id,
                    preview = preview?.summary?.id,
                    layers = preview?.layers,
                    coloring = preview?.coloring ?: ToolpathColoring.FeatureType,
                    selection = state.selection,
                    onSelectionChange = { onIntent(PrepareIntent.Select(it)) },
                    group = state.group,
                    onSelectionToggle = { onIntent(PrepareIntent.ToggleSelected(it)) },
                    onTwoFingerTap = { onIntent(PrepareIntent.Undo) },
                    onThreeFingerTap = { onIntent(PrepareIntent.Redo) },
                    onPlateEdited = { onIntent(PrepareIntent.PlateEdited) },
                    projectRevision = state.plateRevision,
                    frameKey = state.currentPlate,
                    locked = state.plateTask != null || state.meshTool == MeshTool.SIMPLIFY,
                    layOnFace = state.layingOnFace,
                    onLaidOnFace = { onIntent(PrepareIntent.LaidOnFace(it)) },
                    highlightedVolume = list.selectedVolume,
                    handleMode = state.handleMode,
                    handleTransform = if (list.selectedVolume != null) list.volume?.transform else state.transform,
                    // The plate's own wheels sit above the whole dock (it reaches under it).
                    footInset = footInset + footBleed,
                    startInset = sideBleed,
                    focus = focus,
                    wheelSlot = wheelSlot,
                    // The view starts at the screen's top: the toolbar's or the dock's top, as they move.
                    clearBottom = {
                        listOf(
                            if (toolbar) toolbarEdge else Float.NaN,
                            if (wide) Float.NaN else dockEdge,
                        ).filter { !it.isNaN() }.minOrNull() ?: Float.NaN
                    },
                    darkScene = dark,
                    onViewSettled = { frostRequest++ },
                    textSizeMm = tools.emboss.let { emboss ->
                        if (emboss.mode == EmbossMode.TEXT) emboss.letterHeightMm else emboss.svgWidthMm.takeIf { it > 0 } ?: emboss.size?.first
                    },
                    paint = state.paint,
                    paintPalette = state.paint?.let { paletteFor(it.kind, state.choices.slotColoursOrDefault()) }.orEmpty(),
                    // Parts in their filament's colour, as the desktop draws them, one filament or several.
                    filamentColours = state.choices.slotColoursOrDefault(),
                    clearPaintRequest = state.paintClearRequest,
                    paintRevision = state.paintRevision,
                    // The Texture paint shows the relief a bake would make, following every stroke and setting.
                    texturePreview = state.selection?.objectIndex?.takeIf {
                        state.paint?.kind == com.orcamobile.core.model.PaintKind.TEXTURE && tools.texture.preview &&
                            tools.texture.stack.layers.isNotEmpty() && tools.texture.bakingPercent == null
                    },
                    texturePreviewKey = java.util.Objects.hash(state.plateRevision, state.paintRevision, state.paintStrokes, tools.texture.revision),
                    onTexturePreviewBusy = { tools.onTexture(TextureIntent.PreviewBusy(it)) },
                    placingTexture = state.paint?.kind == com.orcamobile.core.model.PaintKind.TEXTURE && tools.texture.placing &&
                        tools.texture.activeLayer != null,
                    onTextureShift = { tools.onTexture(TextureIntent.Place(dxPx = it.x, dyPx = it.y)) },
                    onTextureScale = { tools.onTexture(TextureIntent.Place(scale = it)) },
                    onTextureTurn = { tools.onTexture(TextureIntent.Place(turnDegrees = it)) },
                    onPainted = { onIntent(PrepareIntent.Painted) },
                    onPaintedModifier = { volume ->
                        onIntent(PrepareIntent.PaintedModifierMade(volume))
                        onListIntent(ObjectListIntent.Refresh)
                    },
                    onVolumeSelectionChange = { instance, volume ->
                        onListIntent(ObjectListIntent.SelectVolume(volume, instance?.objectIndex))
                    },
                    cut = cut.request.takeIf { state.meshTool == MeshTool.CUT },
                    cutShowsFace = cut.addingConnectors,
                    onCutChecked = { onCutIntent(CutIntent.Checked(it)) },
                    onCutPlaneTap = { onCutIntent(CutIntent.TapPlane(it)) },
                    onCutHeightDrag = { onCutIntent(CutIntent.MoveHeight(it)) },
                    simplify = state.selection?.takeIf { state.meshTool == MeshTool.SIMPLIFY }?.let {
                        SimplifyTarget(it.objectIndex, list.selectedVolume, state.simplify)
                    },
                    onSimplifyCounted = { onIntent(PrepareIntent.SimplifyCounted(it)) },
                    measure = measure.request.takeIf { state.meshTool == MeshTool.MEASURE },
                    onMeasurePick = { onMeasureIntent(MeasureIntent.Pick(it)) },
                    onMeasured = { onMeasureIntent(MeasureIntent.Measured(it)) },
                    brimEars = tools.ears.instance?.takeIf { state.meshTool == MeshTool.BRIM_EARS }?.let {
                        BrimEarsView(it, tools.ears.ears, tools.ears.selected)
                    },
                    onBrimEarTap = { tap -> tools.onEars(BrimEarsIntent.Tap(tap.bedX, tap.bedY, tap.x, tap.y)) },
                    wipeTower = state.wipeTower.takeIf { state.meshTool == null && state.paint == null },
                    onWipeTowerMoved = { x, y -> onIntent(PrepareIntent.MoveWipeTower(x, y)) },
                    movePosition = { moves.position },
                    onCurrentMove = { moves.current = it },
                    onToolpathTap = { moves.picked = it },
                    toolpathPicked = moves.picked != null,
                    pickingSurface = state.meshTool == MeshTool.EMBOSS,
                    editingText = tools.emboss.editing.takeIf { state.meshTool == MeshTool.EMBOSS },
                    onTextMoved = { tools.onEmboss(EmbossIntent.Moved) },
                    onTextResize = { tools.onEmboss(EmbossIntent.Resize(it)) },
                    onSurfaceTap = { pick -> tools.onEmboss(EmbossIntent.PlaceOn(pick)) },
                    snapshotRequest = stillRequest + frostRequest,
                    // Small for the frost (it softens and stretches it); half size for the still shown,
                    // blurred, behind the settings panel, so it stays crisp under the blur.
                    snapshotScale = if (plateCovered) COVERED_PICTURE_SCALE else FROST_PICTURE_SCALE,
                    onSnapshot = { still ->
                        frost = still
                        if (plateCovered) plateStill = still
                    },
                    modifier = bleedArea,
                )
                plateStill?.let { still ->
                    Image(still, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = bleedArea)
                }
                // Frost from just above the dock (or the empty plate's choices) down: no line between.
                val edge = listOf(
                    dockEdge,
                    if (empty && !wide) cardEdge else Float.NaN,
                    if (toolbar && !wide) toolbarEdge else Float.NaN,
                ).filter { !it.isNaN() }.minOrNull()
                if (edge != null) {
                    val feather = if (wide) 96.dp else 140.dp
                    val lead = with(density) { (feather - 12.dp).toPx() }
                    // The view starts at the screen's top and past the start padding.
                    ProgressiveFrost(
                        still = frost,
                        clearUntil = if (wide) edge - with(density) { startPad.toPx() } + lead else edge - lead,
                        feather = feather,
                        across = wide,
                        reverse = wide,
                        modifier = bleedArea.glassSource(plateGlass),
                    )
                }
                // An empty plate asks for something to print, in its lower half; the upper shows the plate
                // (on its side, the dock at the left holds the choices).
                if (empty && !wide) {
                    EmptyPlateCard(
                        onIntent,
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = dockCover)
                            .onGloballyPositioned { cardEdge = it.boundsInRoot().top },
                    )
                }
                // Turning or sizing an object, the plate's foot holds the thumbwheel instead of the toolbar.
                if (toolbar) {
                    // Upright it rides on the dock, in the lower half; on its side, at the plate's foot.
                    PlateToolbar(
                        state,
                        onIntent,
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp + dockCover)
                            .onGloballyPositioned { toolbarEdge = it.boundsInRoot().top },
                    )
                }
                val gestureHint = when {
                    state.paint != null -> R.string.prepare_paint_gestures
                    state.meshTool == MeshTool.CUT -> R.string.prepare_cut_gestures
                    state.meshTool == MeshTool.MEASURE -> R.string.prepare_measure_gestures
                    state.meshTool == MeshTool.BRIM_EARS -> R.string.prepare_ears_gestures
                    state.meshTool == MeshTool.EMBOSS && tools.emboss.editing != null -> R.string.prepare_emboss_editing_gestures
                    state.meshTool == MeshTool.EMBOSS -> R.string.prepare_emboss_gestures
                    else -> null
                }
                if (gestureHint != null && preview == null) {
                    // At the top, between undo and redo: the foot holds the tools' wheels and panels.
                    Text(
                        stringResource(gestureHint),
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(start = 64.dp, end = 64.dp, top = 12.dp)
                            .glass(MaterialTheme.shapes.medium, blur = false)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (state.project != null && preview == null && (state.meshTool == null || state.meshTool == MeshTool.EMBOSS)) {
                    // Undo in the top left corner, redo mirroring it in the top right.
                    GlassIconButton(
                        icon = OrcaIcons.Undo,
                        contentDescription = stringResource(R.string.prepare_undo),
                        onClick = { onIntent(PrepareIntent.Undo) },
                        enabled = state.canUndo && state.historyUsable,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    )
                    GlassIconButton(
                        icon = OrcaIcons.Redo,
                        contentDescription = stringResource(R.string.prepare_redo),
                        onClick = { onIntent(PrepareIntent.Redo) },
                        enabled = state.canRedo && state.historyUsable,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    )
                }
                PlateStatus(
                    state,
                    onIntent,
                    Modifier.align(Alignment.TopCenter).padding(top = if (state.preview is PreviewUiState.Ready) 56.dp else 8.dp),
                )
                if (preview == null && state.wipeTower?.overlapsObjects == true && state.meshTool == null && state.paint == null) {
                    Text(
                        stringResource(R.string.prepare_wipe_tower_overlaps),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 88.dp + footInset)
                            .background(MaterialTheme.colorScheme.errorContainer, MaterialTheme.shapes.small)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (state.loading || state.preview is PreviewUiState.Loading) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                if (preview != null) {
                    // A line tapped on the plate: what it prints, under the Prepare / Preview toggle.
                    ToolpathInfoCard(
                        point = moves.picked,
                        multiFilament = multiFilament,
                        onClose = { moves.picked = null },
                        modifier = Modifier.align(Alignment.TopCenter).padding(start = 12.dp, end = 12.dp, top = 60.dp),
                    )
                }
                if (state.preview is PreviewUiState.Ready) {
                    PlateModeToggle(
                        showingPreview = state.showingPreview,
                        onShowPreview = { onIntent(PrepareIntent.ShowPreview(it)) },
                        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
                    )
                }
            }
            Dock(
                open = dockOpen || wide,
                onOpenChange = { dockOpen = it },
                summary = dockSummary(state),
                onFolded = { peek = it },
                side = wide,
                maxHeight = dockMax,
                onSummary = { presetsOpen = true },
                modifier = if (wide) {
                    Modifier.align(Alignment.CenterStart).width(sideWidth).fillMaxHeight()
                        .onGloballyPositioned { dockEdge = it.boundsInRoot().right }
                } else {
                    Modifier.align(Alignment.BottomCenter).onSizeChanged { docked = it.height }
                        .onGloballyPositioned { dockEdge = it.boundsInRoot().top }
                },
                bar = { SliceStatus(state, onDetails = { sliceDetails = true }) },
            ) {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (empty && wide) EmptyPlateCard(onIntent, Modifier.align(Alignment.CenterHorizontally))
                if (state.project != null) PlateStrip(state, onIntent, Modifier.fillMaxWidth())
                if (preview == null && state.selection != null && state.group.isEmpty() && state.plateEditable && state.meshTool == null) {
                    HandleModePicker(
                        mode = state.handleMode,
                        onMode = { onIntent(PrepareIntent.SetHandleMode(it)) },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
                wheelSlot.content?.invoke(Modifier.fillMaxWidth())
                // The selected object's or the tool's panel; the dock scrolls past its most (half
                // the screen at the foot) only on a screen too short for it.
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                if (preview == null && state.meshTool == MeshTool.CUT) {
                    CutPanel(cut, state.selectedObjectName.orEmpty(), onCutIntent)
                } else if (preview == null && state.meshTool == MeshTool.LAYERS) {
                    LayerHeightPanel(tools.layers, state.selectedObjectName.orEmpty(), tools.onLayers) {
                        onIntent(PrepareIntent.CloseMeshTool)
                    }
                } else if (preview == null && state.meshTool == MeshTool.BRIM_EARS) {
                    BrimEarsPanel(tools.ears, state.selectedObjectName.orEmpty(), tools.onEars) {
                        onIntent(PrepareIntent.CloseMeshTool)
                    }
                } else if (preview == null && state.meshTool == MeshTool.EMBOSS) {
                    EmbossPanel(
                        state = tools.emboss,
                        canPlaceOnObject = state.project?.objects?.isNotEmpty() == true,
                        onIntent = tools.onEmboss,
                        onPickSvg = tools.onPickSvg,
                        onAddAsObject = {
                            val outline = state.bed?.outline
                            val x = outline?.let { (it.minOf { p -> p.first } + it.maxOf { p -> p.first }) / 2 } ?: 110.0
                            val y = outline?.let { (it.minOf { p -> p.second } + it.maxOf { p -> p.second }) / 2 } ?: 110.0
                            tools.onEmboss(EmbossIntent.AddAsObject(x, y))
                        },
                        onDone = { onIntent(PrepareIntent.CloseMeshTool) },
                    )
                } else if (preview == null && state.meshTool == MeshTool.MEASURE) {
                    MeasurePanel(measure, onMeasureIntent)
                } else if (preview == null && state.meshTool == MeshTool.SIMPLIFY) {
                    SimplifyPanel(state, list.volume?.name, list.busy, onIntent) { settings ->
                        onListIntent(ObjectListIntent.Simplify(list.selectedVolume, settings))
                        onIntent(PrepareIntent.CloseMeshTool)
                    }
                } else if (preview == null && state.paint != null) {
                    PaintPanel(
                        state,
                        onIntent,
                        list,
                        onListIntent,
                        { volume -> onOpenObjectSettings(volume, null) },
                        list.fuzzySkinDisabled,
                        { onListIntent(ObjectListIntent.EnablePaintedFuzzySkin) },
                        tools.texture,
                        tools.onTexture,
                        tools.onPickTexture,
                    )
                } else if (preview == null) {
                    ObjectPanel(state, list, onIntent, onListIntent, onPickFile, onOpenObjectSettings)
                }
                preview?.let { PreviewCard(it, moves, multiFilament, onIntent) }
                (state.preview as? PreviewUiState.Failed)?.let {
                    Text(stringResource(R.string.prepare_preview_failed, it.message), color = MaterialTheme.colorScheme.error)
                }
                }
            }
        }
        }
    }
    }
    if (presetsOpen) {
        ModalBottomSheet(onDismissRequest = { presetsOpen = false }) {
            Column(
                Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.prepare_presets_title), style = MaterialTheme.typography.titleLarge)
                PresetBar(state, onIntent)
            }
        }
    }
    state.unsaved?.let { prompt ->
        key(prompt) {
            UnsavedChangesDialog(
                changes = prompt.changes,
                from = prompt.from,
                to = prompt.to,
                canSave = true,
                error = prompt.error,
                onKeep = { onIntent(PrepareIntent.ResolveUnsaved(UnsavedChoice.Keep)) },
                onDiscard = { onIntent(PrepareIntent.ResolveUnsaved(UnsavedChoice.Discard)) },
                onSave = { name -> onIntent(PrepareIntent.ResolveUnsaved(UnsavedChoice.Save(name))) },
                onDismiss = { onIntent(PrepareIntent.ResolveUnsaved(null)) },
            )
        }
    }
    if (sliceDetails && (state.slice is SliceUiState.Done || state.slice is SliceUiState.Failed)) SliceDetailsSheet(state, onIntent, onOpenSetting) { sliceDetails = false }
    if (sending && state.slice is SliceUiState.Done) {
        ModalBottomSheet(onDismissRequest = { sending = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                PrintHostCard(state.printHost, state.choices, onIntent)
            }
        }
    }
}

/** Kept for the plate's toolbar at the foot of its part of the screen: the plate centres above it. */
private val TOOLBAR_ROOM = 88.dp

/** How long after a change the plate is pictured for its frost (it has drawn by then). */
private const val FROST_SETTLE_MILLIS = 150L


/**
 * Slicing's next step, at the top right: Slice; while slicing, its progress
 * (a tap cancels); once sliced, Send. Each swaps in with a springy pop.
 */
@Composable
private fun SliceAction(state: PrepareUiState, onIntent: (PrepareIntent) -> Unit, onSend: () -> Unit) {
    val slice = state.slice
    val step = when (slice) {
        is SliceUiState.Running -> SliceStep.CANCEL
        is SliceUiState.Done -> SliceStep.SEND
        else -> SliceStep.SLICE
    }
    AnimatedContent(
        targetState = step,
        transitionSpec = {
            (fadeIn(OrcaMotion.smooth()) + scaleIn(OrcaMotion.bouncy(), initialScale = 0.8f)) togetherWith
                (fadeOut(OrcaMotion.snappy()) + scaleOut(OrcaMotion.snappy(), targetScale = 0.9f)) using
                SizeTransform(clip = false) { _, _ -> OrcaMotion.bouncy() }
        },
        contentAlignment = Alignment.CenterEnd,
        label = "sliceStep",
    ) { shown ->
        val padding = PaddingValues(horizontal = 18.dp)
        when (shown) {
            SliceStep.SLICE -> Button(
                onClick = { onIntent(PrepareIntent.Slice) },
                enabled = state.instancesOn(state.currentPlate) > 0,
                contentPadding = padding,
                modifier = Modifier.height(SLICE_ACTION_HEIGHT),
            ) { Text(stringResource(R.string.prepare_slice_short)) }
            SliceStep.CANCEL -> {
                val percent = (slice as? SliceUiState.Running)?.percent?.coerceIn(0, 100) ?: 0
                val cancel = stringResource(R.string.prepare_slice_cancel)
                FilledTonalButton(
                    onClick = { onIntent(PrepareIntent.CancelSlice) },
                    contentPadding = PaddingValues(start = 12.dp, end = 14.dp),
                    modifier = Modifier.height(SLICE_ACTION_HEIGHT).semantics { contentDescription = cancel },
                ) {
                    CircularProgressIndicator(progress = { percent / 100f }, modifier = Modifier.size(18.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("$percent%", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
            SliceStep.SEND -> Button(onClick = onSend, contentPadding = padding, modifier = Modifier.height(SLICE_ACTION_HEIGHT)) {
                Text(stringResource(R.string.prepare_send))
            }
        }
    }
}

/** Slicing's next step. */
private enum class SliceStep { SLICE, CANCEL, SEND }

/** The slice button's height: it sits among the top bar's icon buttons. */
private val SLICE_ACTION_HEIGHT = 44.dp

/**
 * How slicing is going, at the dock's foot: its progress, what it came to (a
 * tap shows the details and what to check) or why it failed. Nothing until
 * something is sliced.
 */
@Composable
private fun SliceStatus(state: PrepareUiState, onDetails: () -> Unit) {
    val slice = state.slice
    if (slice is SliceUiState.Idle && state.presets != null) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (slice is SliceUiState.Running) {
            LinearProgressIndicator(progress = { slice.percent.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
        }
        val (headline, detail) = sliceSummary(state)
        val failed = slice is SliceUiState.Failed
        val hasDetails = slice is SliceUiState.Done || (failed && (slice as SliceUiState.Failed).details.isNotEmpty())
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(enabled = hasDetails, onClick = onDetails)
                .padding(vertical = 4.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                headline,
                style = MaterialTheme.typography.bodyMedium,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (slice is SliceUiState.Done && slice.warnings.isNotEmpty()) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The slice status's line and, under it, the smaller one (or none). */
@Composable
private fun sliceSummary(state: PrepareUiState): Pair<String, String?> = when (val slice = state.slice) {
    SliceUiState.Idle -> (if (state.presets == null) stringResource(R.string.prepare_slice_no_presets_short) else "") to null
    is SliceUiState.Running -> {
        val all = state.slicingAll
        (if (all == null) "${slice.percent}% · ${slice.message}" else stringResource(R.string.prepare_slice_plate_of, all.first, all.second, slice.percent, slice.message)) to null
    }
    is SliceUiState.Done -> {
        val statistics = slice.statistics
        val minutes = (statistics.printTimeSeconds / 60).toInt()
        stringResource(
            R.string.prepare_slice_summary,
            minutes / 60,
            minutes % 60,
            String.format(Locale.ROOT, "%.1f", statistics.filamentUsedGrams),
            statistics.layerCount,
        ) to if (slice.warnings.isEmpty()) {
            stringResource(R.string.prepare_slice_see_details)
        } else {
            pluralStringResource(R.plurals.prepare_slice_checks, slice.warnings.size, slice.warnings.size)
        }
    }
    SliceUiState.Canceled -> stringResource(R.string.prepare_slice_canceled) to null
    is SliceUiState.Failed -> slice.message to stringResource(R.string.prepare_slice_see_details).takeIf { slice.details.isNotEmpty() }
}

/** What slicing found: the statistics and what to check, with their fixes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SliceDetailsSheet(state: PrepareUiState, onIntent: (PrepareIntent) -> Unit, onOpenSetting: (String) -> Unit, onDismiss: () -> Unit) {
    val onFix: (SliceFix) -> Unit = { fix ->
        onDismiss()
        if (fix is SliceFix.OpenSetting) onOpenSetting(fix.key) else onIntent(PrepareIntent.ApplySliceFix(fix))
    }
    val objects = state.project?.objects.orEmpty()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.prepare_slice_details_title), style = MaterialTheme.typography.titleLarge)
            when (val slice = state.slice) {
                is SliceUiState.Done -> {
                    SliceStatisticsView(slice.statistics)
                    SliceMessagesView(slice.warnings, objects, onFix)
                }
                is SliceUiState.Failed -> {
                    Text(slice.message, color = MaterialTheme.colorScheme.error)
                    SliceMessagesView(slice.details, objects, onFix)
                }
                else -> Unit
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlateModeToggle(showingPreview: Boolean, onShowPreview: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val labels = listOf(R.string.prepare_mode_model, R.string.prepare_mode_preview)
    SingleChoiceSegmentedButtonRow(modifier) {
        labels.forEachIndexed { index, label ->
            SegmentedButton(
                selected = showingPreview == (index == 1),
                onClick = { onShowPreview(index == 1) },
                shape = SegmentedButtonDefaults.itemShape(index, labels.size, baseShape = OctagonShape),
            ) { Text(stringResource(label)) }
        }
    }
}

/** Which preset list a choice sheet is open for. */
private enum class PresetField(val kind: PresetKind?) {
    VENDOR(null),
    PRINTER(PresetKind.PRINTER),
    PROCESS(PresetKind.PROCESS),
    FILAMENT(PresetKind.FILAMENT),
}

/**
 * The presets the plate slices with, changeable right here: printer, process and
 * filament chips (shared with the start screen) and the way into every setting.
 */
@Composable
private fun PresetBar(state: PrepareUiState, onIntent: (PrepareIntent) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf<PresetField?>(null) }
    val choices = state.choices
    CenteredScrollRow(contentPadding = PaddingValues(0.dp)) {
        PresetChip(stringResource(R.string.prepare_preset_vendor), choices.vendor, enabled = choices.vendors.isNotEmpty()) { choosing = PresetField.VENDOR }
        PresetChip(
            stringResource(R.string.prepare_preset_printer),
            choices.printer,
            enabled = choices.printers.isNotEmpty(),
            modified = PresetKind.PRINTER in state.modifiedKinds,
        ) { choosing = PresetField.PRINTER }
        PresetChip(
            stringResource(R.string.prepare_preset_process),
            choices.process,
            enabled = choices.processes.isNotEmpty(),
            modified = PresetKind.PROCESS in state.modifiedKinds,
        ) { choosing = PresetField.PROCESS }
    }
    FilamentBar(choices, onIntent, modified = PresetKind.FILAMENT in state.modifiedKinds)
    if (choices.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    choices.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

    choosing?.let { field ->
        val (title, options, selected) = when (field) {
            PresetField.VENDOR -> Triple(R.string.prepare_preset_vendor, choices.vendors, choices.vendor)
            PresetField.PRINTER -> Triple(R.string.prepare_preset_printer, choices.printers, choices.printer)
            PresetField.PROCESS -> Triple(R.string.prepare_preset_process, choices.processes, choices.process)
            PresetField.FILAMENT -> Triple(R.string.prepare_preset_filament, choices.filaments, choices.filament)
        }
        ChoiceSheet(
            title = stringResource(title),
            options = options,
            selected = selected,
            onSelect = { choice ->
                onIntent(
                    when (field) {
                        PresetField.VENDOR -> PrepareIntent.SelectVendor(choice)
                        PresetField.PRINTER -> PrepareIntent.SelectPrinter(choice)
                        PresetField.PROCESS -> PrepareIntent.SelectProcess(choice)
                        PresetField.FILAMENT -> PrepareIntent.SelectFilament(choice)
                    },
                )
                // A new vendor needs a printer next.
                if (field == PresetField.VENDOR) choosing = PresetField.PRINTER
            },
            onDismiss = { if (choosing == field) choosing = null },
            searchHint = stringResource(R.string.prepare_search),
            marked = field.kind?.let(choices::userNames).orEmpty(),
            markLabel = stringResource(R.string.prepare_preset_yours),
        )
    }
}

@Composable
private fun PresetChip(label: String, value: String?, enabled: Boolean, modified: Boolean = false, onClick: () -> Unit) {
    GlassSurface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        blur = false,
    ) {
        Column(Modifier.widthIn(max = 220.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                if (modified) stringResource(R.string.prepare_preset_modified, label) else label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                value ?: stringResource(R.string.prepare_preset_none),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Which layers to show and what colors the toolpaths, as in the desktop preview's slider and legend. */
@Composable
private fun PreviewCard(preview: PreviewUiState.Ready, moves: PreviewMoves, multiFilament: Boolean, onIntent: (PrepareIntent) -> Unit) {
    val summary = preview.summary
    val haptics = rememberHaptics()
    StatusCard(title = stringResource(R.string.prepare_preview_title)) {
        val zs = summary.layerZs
        Text(
            stringResource(
                R.string.prepare_preview_layers,
                preview.layers.first + 1,
                preview.layers.last + 1,
                summary.layerCount,
                String.format(Locale.ROOT, "%.2f", zs.getOrElse(preview.layers.last) { 0f }),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (summary.layerCount > 1) {
            RangeSlider(
                value = preview.layers.first.toFloat()..preview.layers.last.toFloat(),
                onValueChange = { range ->
                    val layers = range.start.roundToInt()..range.endInclusive.roundToInt()
                    // A tick for every layer the slider passes.
                    if (layers != preview.layers) {
                        haptics.detent(major = layers.last % 10 == 0 || layers.first % 10 == 0)
                        moves.layersMoved()
                    }
                    onIntent(PrepareIntent.SetPreviewLayers(layers))
                },
                valueRange = 0f..(summary.layerCount - 1).toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // The moves of the top shown layer, and playing the print.
        MoveControls(moves, multiFilament)
        val coloringLabels = ToolpathColoring.entries.associateWith { stringResource(it.labelRes()) }
        DropdownField(
            label = stringResource(R.string.prepare_preview_coloring),
            options = coloringLabels.values.toList(),
            selected = coloringLabels.getValue(preview.coloring),
            onSelect = { label ->
                coloringLabels.entries.firstOrNull { it.value == label }?.let { onIntent(PrepareIntent.SetPreviewColoring(it.key)) }
            },
        )
    }
}

private fun ToolpathColoring.labelRes(): Int = when (this) {
    ToolpathColoring.FeatureType -> R.string.prepare_coloring_feature_type
    ToolpathColoring.Height -> R.string.prepare_coloring_height
    ToolpathColoring.Width -> R.string.prepare_coloring_width
    ToolpathColoring.Speed -> R.string.prepare_coloring_speed
    ToolpathColoring.FanSpeed -> R.string.prepare_coloring_fan_speed
    ToolpathColoring.Temperature -> R.string.prepare_coloring_temperature
    ToolpathColoring.VolumetricFlowRate -> R.string.prepare_coloring_flow
    ToolpathColoring.LayerTime -> R.string.prepare_coloring_layer_time
    ToolpathColoring.Filament -> R.string.prepare_coloring_filament
}

@Composable
private fun SliceStatisticsView(statistics: SliceStatistics) {
    val minutes = (statistics.printTimeSeconds / 60).toInt()
    Text(stringResource(R.string.prepare_stats_time, minutes / 60, minutes % 60))
    Text(
        stringResource(
            R.string.prepare_stats_filament,
            String.format(Locale.ROOT, "%.2f", statistics.filamentUsedMm / 1000),
            String.format(Locale.ROOT, "%.1f", statistics.filamentUsedGrams),
        ),
    )
    Text(stringResource(R.string.prepare_stats_layers, statistics.layerCount))
}

/** How the printer starts the print: the choices desktop OrcaSlicer offers for ElegooLink. */
@Composable
private fun StartOptions(options: PrintStartOptions, enabled: Boolean, onIntent: (PrepareIntent) -> Unit) {
    Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LabeledSwitch(stringResource(R.string.prepare_start_bed_leveling), options.heatedBedLeveling, enabled) {
            onIntent(PrepareIntent.SetHeatedBedLeveling(it))
        }
        LabeledSwitch(stringResource(R.string.prepare_start_time_lapse), options.timeLapse, enabled) {
            onIntent(PrepareIntent.SetTimeLapse(it))
        }
        Text(stringResource(R.string.prepare_start_plate), style = MaterialTheme.typography.labelLarge)
        BuildPlateSide.entries.forEach { side ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = options.plate == side, enabled = enabled, role = Role.RadioButton) {
                        onIntent(PrepareIntent.SetBuildPlate(side))
                    },
            ) {
                RadioButton(selected = options.plate == side, onClick = null, enabled = enabled)
                Text(
                    stringResource(
                        when (side) {
                            BuildPlateSide.TEXTURED -> R.string.prepare_start_plate_textured
                            BuildPlateSide.SMOOTH -> R.string.prepare_start_plate_smooth
                        },
                    ),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun LabeledSwitch(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun PrintHostCard(host: PrintHostUiState, choices: PresetChoices, onIntent: (PrepareIntent) -> Unit) {
    val busy = host.status is PrintHostStatus.Sending
    val askForNotifications = rememberAskForNotifications()
    StatusCard(title = stringResource(R.string.prepare_host_title)) {
        if (host.printers.isEmpty()) {
            Text(stringResource(R.string.prepare_host_no_printers), style = MaterialTheme.typography.bodyMedium)
            PrimaryPillButton(
                text = stringResource(R.string.prepare_host_add_printer),
                onClick = { onIntent(PrepareIntent.AddPrinter) },
                modifier = Modifier.fillMaxWidth(),
            )
            return@StatusCard
        }
        // Names can repeat; the address tells them apart.
        val labels = host.printers.associate { it.id to "${it.name} · ${it.host.baseUrl}" }
        DropdownField(
            label = stringResource(R.string.prepare_host_printer),
            options = host.printers.map { labels.getValue(it.id) },
            selected = host.printerId?.let(labels::get).orEmpty(),
            onSelect = { label -> labels.entries.firstOrNull { it.value == label }?.let { onIntent(PrepareIntent.SelectSendTarget(it.key)) } },
            enabled = !busy,
        )
        TextButton(onClick = { onIntent(PrepareIntent.AddPrinter) }, enabled = !busy) {
            Text(stringResource(R.string.prepare_host_add_printer))
        }
        if (host.slots.any { it.loaded }) FilamentMapping(host, choices, enabled = !busy, onIntent)
        val printsOnSend = host.config?.type?.printsWhatItIsSent == true
        if (printsOnSend) {
            Text(stringResource(R.string.prepare_host_prints_on_send), style = MaterialTheme.typography.bodySmall)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = host.startPrint, onCheckedChange = { onIntent(PrepareIntent.SetStartPrint(it)) }, enabled = !busy)
                Text(stringResource(R.string.prepare_host_start_print))
            }
        }
        if ((host.startPrint || printsOnSend) && host.takesStartOptions) StartOptions(host.startOptions, enabled = !busy, onIntent)
        when (val status = host.status) {
            PrintHostStatus.Idle -> Unit
            is PrintHostStatus.Sending -> {
                LinearProgressIndicator(progress = { status.percent / 100f }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.prepare_host_sending, status.percent), style = MaterialTheme.typography.bodySmall)
            }
            is PrintHostStatus.Sent -> Text(
                stringResource(if (status.printing) R.string.prepare_host_sent_printing else R.string.prepare_host_sent),
            )
            is PrintHostStatus.Failed -> Text(status.message, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TonalPillButton(
                text = stringResource(R.string.prepare_host_open_printer),
                onClick = { onIntent(PrepareIntent.OpenPrinter) },
                enabled = host.printer != null,
                modifier = Modifier.weight(1f),
            )
            PrimaryPillButton(
                text = stringResource(R.string.prepare_host_send),
                onClick = {
                    askForNotifications()
                    onIntent(PrepareIntent.SendToPrinter)
                },
                enabled = host.config != null && !busy,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Which of the printer's slots each filament prints from, as the desktop's AMS mapping: suggested, changeable. */
@Composable
private fun FilamentMapping(host: PrintHostUiState, choices: PresetChoices, enabled: Boolean, onIntent: (PrepareIntent) -> Unit) {
    val colours = choices.slotColoursOrDefault()
    val loaded = host.slots.filter { it.loaded }
    Text(stringResource(R.string.prepare_host_filaments), style = MaterialTheme.typography.titleSmall)
    for (filament in choices.slots.indices) {
        val chosen = host.filamentSlots[filament]?.let { index -> loaded.firstOrNull { it.index == index } }
        var open by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilamentSwatch(colours.getOrElse(filament) { Color.Gray }, filament + 1, size = 24)
            Text(choices.slots[filament].preset, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("→")
            Box {
                TextButton(onClick = { open = true }, enabled = enabled) {
                    if (chosen != null) SlotDot(chosen)
                    Text(chosen?.let { slotLabel(loaded, it) } ?: stringResource(R.string.prepare_host_slot_printer))
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for (slot in loaded) {
                        DropdownMenuItem(
                            text = { Text(slotLabel(loaded, slot)) },
                            leadingIcon = { SlotDot(slot) },
                            onClick = {
                                open = false
                                onIntent(PrepareIntent.SetFilamentSlot(filament, slot.index))
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.prepare_host_slot_printer)) },
                        onClick = {
                            open = false
                            onIntent(PrepareIntent.SetFilamentSlot(filament, null))
                        },
                    )
                }
            }
        }
        val type = FilamentMatching.materialOf(choices.slots[filament].preset)
        if (chosen != null && type != null && !FilamentMatching.sameMaterial(type, chosen.type)) {
            Text(stringResource(R.string.prepare_host_slot_mismatch, chosen.type.orEmpty(), type), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** "2 · PLA Basic": the slot's place among the loaded ones, and what it holds. */
private fun slotLabel(loaded: List<FilamentSlotState>, slot: FilamentSlotState): String =
    listOfNotNull((loaded.indexOf(slot) + 1).toString(), slot.name ?: slot.type).joinToString(" · ")

@Composable
private fun SlotDot(slot: FilamentSlotState) {
    Box(
        Modifier.padding(end = 6.dp).size(14.dp)
            .background(slot.colour?.let(::parseFilamentColour) ?: Color.Gray, OctagonShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, OctagonShape),
    )
}

/** Move, rotate or scale: what the handles at the plate's right edge do, as the desktop's gizmo toolbar. */
@Composable
private fun HandleModePicker(mode: HandleMode, onMode: (HandleMode) -> Unit, modifier: Modifier = Modifier) {
    GlassSurface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        blur = false,
    ) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (entry in HandleMode.entries) {
                FilterChip(
                    selected = mode == entry,
                    onClick = { onMode(entry) },
                    label = {
                        Text(
                            stringResource(
                                when (entry) {
                                    HandleMode.MOVE -> R.string.prepare_handle_move
                                    HandleMode.ROTATE -> R.string.prepare_handle_rotate
                                    HandleMode.SCALE -> R.string.prepare_handle_scale
                                },
                            ),
                        )
                    },
                )
            }
        }
    }
}

/** The object tools' states and how to change them, for [PrepareScreen]. */
data class ObjectToolsUi(
    val layers: LayerHeightUiState = LayerHeightUiState(),
    val onLayers: (LayerHeightIntent) -> Unit = {},
    val ears: BrimEarsUiState = BrimEarsUiState(),
    val onEars: (BrimEarsIntent) -> Unit = {},
    val emboss: EmbossUiState = EmbossUiState(),
    val onEmboss: (EmbossIntent) -> Unit = {},
    val onPickSvg: () -> Unit = {},
    val texture: TextureUiState = TextureUiState(),
    val onTexture: (TextureIntent) -> Unit = {},
    val onPickTexture: () -> Unit = {},
)

/**
 * What the plate's moments feel like: a tick as an object is picked, a light
 * tick every tenth of a slice, a swell and two clicks when it's done (two
 * knocks when it fails), the same when a print is sent or isn't. Only on
 * changes seen here: coming back to the screen plays nothing.
 */
@Composable
private fun PrepareFeel(state: PrepareUiState) {
    val haptics = rememberHaptics()
    var selection by remember { mutableStateOf(state.selection) }
    LaunchedEffect(state.selection) {
        if (state.selection != null && state.selection != selection) haptics.tick()
        selection = state.selection
    }
    val slice = state.slice
    var sliced by remember { mutableStateOf(slice) }
    val tenth = (slice as? SliceUiState.Running)?.percent?.div(10)
    var lastTenth by remember { mutableStateOf(tenth) }
    LaunchedEffect(tenth) {
        if (tenth != null && lastTenth != null && tenth > lastTenth!!) haptics.tick()
        lastTenth = tenth
    }
    LaunchedEffect(slice::class) {
        if (sliced is SliceUiState.Running) {
            when (slice) {
                is SliceUiState.Done -> haptics.success()
                is SliceUiState.Failed -> haptics.error()
                else -> Unit
            }
        }
        sliced = slice
    }
    val status = state.printHost.status
    var sent by remember { mutableStateOf(status) }
    LaunchedEffect(status::class) {
        if (sent is PrintHostStatus.Sending) {
            when (status) {
                is PrintHostStatus.Sent -> haptics.success()
                is PrintHostStatus.Failed -> haptics.error()
                else -> Unit
            }
        }
        sent = status
    }
}

/** The size of the plate's picture for the frost, of the view's. */
private const val FROST_PICTURE_SCALE = 0.1f

/** The size of the plate's still behind the settings panel, of the view's. */
private const val COVERED_PICTURE_SCALE = 0.5f
