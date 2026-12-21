package com.orcamobile.core.viewport

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.orcamobile.core.designsystem.component.ValueWheel
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.theme.Facets
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.engine.EngineLibrary
import com.orcamobile.core.engine.MeshToolsJson
import com.orcamobile.core.engine.NativePreviewRegistry
import com.orcamobile.core.engine.NativeProjectRegistry
import com.orcamobile.core.engine.ObjectToolsJson
import com.orcamobile.core.model.BedShape
import com.orcamobile.core.model.BrimEar
import com.orcamobile.core.model.CutCheck
import com.orcamobile.core.model.CutPlanePoint
import com.orcamobile.core.model.CutRequest
import com.orcamobile.core.model.EmbossTarget
import com.orcamobile.core.model.FeaturePick
import com.orcamobile.core.model.InstanceRef
import com.orcamobile.core.model.InstanceTransform
import com.orcamobile.core.model.MeasureOutcome
import com.orcamobile.core.model.MeasureRequest
import com.orcamobile.core.model.PaintBrush
import com.orcamobile.core.model.PaintKind
import com.orcamobile.core.model.PreviewId
import com.orcamobile.core.model.ProjectId
import com.orcamobile.core.model.SimplifyCounts
import com.orcamobile.core.model.SimplifyTarget
import com.orcamobile.core.model.ToolpathColoring
import com.orcamobile.core.model.ToolpathPoint
import com.orcamobile.core.model.WipeTower
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The 3D plate: the printer's bed and the loaded project, or the sliced
 * toolpaths when [preview] is set (layers [layers], colored by [coloring]).
 *
 * Gestures (see docs/proposal/tech-stack-and-architecture.md, section 4):
 * - one finger orbits the camera; two fingers pan, and pinching zooms around them;
 * - a double tap frames the model;
 * - a tap selects the object under it, or clears the selection on empty space;
 * - a finger that starts on the selected object drags it across the bed;
 * - twisting two fingers turns the selected object about the vertical axis;
 * - with [layOnFace] on, a tap on an object lays it on the side tapped instead
 *   of selecting ([onLaidOnFace] reports which);
 * - a tap on a modifier, negative volume or other see-through volume picks it
 *   ([onVolumeSelectionChange]); while one is picked, a tap on a part of the same
 *   object picks that part, and a drag, twist or the height handle moves the
 *   picked volume instead of the object.
 *
 * Editing happens in the engine directly. [onPlateEdited] reports, once per
 * gesture, that the placement changed, so earlier slicing results are stale.
 * The selection is hoisted: [selection] is shown, [onSelectionChange] asks to change it.
 */
@Composable
fun PlateViewport(
    bed: BedShape?,
    project: ProjectId?,
    modifier: Modifier = Modifier,
    preview: PreviewId? = null,
    layers: IntRange? = null,
    coloring: ToolpathColoring = ToolpathColoring.FeatureType,
    selection: InstanceRef? = null,
    onSelectionChange: (InstanceRef?) -> Unit = {},
    /**
     * Other instances selected with [selection]: drawn selected, and a drag or a
     * twist moves them with it. A long press on an object adds it to the
     * selection or takes it out ([onSelectionToggle]).
     */
    group: List<InstanceRef> = emptyList(),
    onSelectionToggle: (InstanceRef) -> Unit = {},
    /** A quick tap with two fingers (undo) or three (redo), as the desktop's shortcuts. */
    onTwoFingerTap: () -> Unit = {},
    onThreeFingerTap: () -> Unit = {},
    onPlateEdited: () -> Unit = {},
    /** Grows when the engine moved the objects without a gesture, so they are redrawn. */
    projectRevision: Int = 0,
    /** Changes when the plate shows something else (another plate): the camera frames it then, and only then. */
    frameKey: Int = 0,
    /** The engine is changing the plate: taps and drags only move the camera. */
    locked: Boolean = false,
    layOnFace: Boolean = false,
    onLaidOnFace: (InstanceRef) -> Unit = {},
    /** A volume of the selected object to highlight (its index in the object), for the object list. */
    highlightedVolume: Int? = null,
    /** A volume was picked on the plate (its instance and index in the object), or none. */
    onVolumeSelectionChange: (InstanceRef?, Int?) -> Unit = { _, _ -> },
    /**
     * The handles at the plate's right edge for the selection: MOVE shows a height
     * handle for a picked volume; ROTATE one per axis; SCALE one per axis and one
     * for all three. Drag a handle up or down.
     */
    handleMode: HandleMode = HandleMode.MOVE,
    /** The selection's transform (or its picked part's): the values the rotate and scale wheels start from. */
    handleTransform: InstanceTransform? = null,
    /** How much of the plate's foot something covers (an opened dock): the wheels sit above it. */
    footInset: Dp = 0.dp,
    /** How much of the plate's right side something covers (a dock standing there): the wheels keep left of it. */
    endInset: Dp = 0.dp,
    /** How much of the plate's left side something covers (menus standing there): the wheels keep right of it. */
    startInset: Dp = 0.dp,
    /**
     * The part of the view no menu covers, px in this view (null: all of it): the
     * plate centres in it and is framed to it. A new one frames it again.
     */
    focus: Rect? = null,
    /**
     * Where the turning and sizing wheels go (null: along the plate's foot): the
     * host shows [WheelSlot.content] among its menus, off the plate.
     */
    wheelSlot: WheelSlot? = null,
    /**
     * Where the plate stops being clear, px from this view's top: the top of
     * the menus at its foot, read as they move (null or NaN: [footInset] above
     * the bottom). The height wheel at the plate's right keeps above it.
     */
    clearBottom: (() -> Float)? = null,
    /** A showcase round (null: none): the parts print up and the camera turns; a new round starts over. */
    showcase: Int? = null,
    /** The build area by night: a dark backdrop and floor round the plate. */
    darkScene: Boolean = false,
    /** After every gesture on the plate (an orbit, a pan, a zoom, a drag): the view may have changed. */
    onViewSettled: () -> Unit = {},
    /** The text being placed: its letters' height (or picture's width), mm, read beside the size wheel's percent. */
    textSizeMm: Double? = null,
    /**
     * Painting the selected object with this brush: one finger paints, two turn
     * and zoom the camera, and nothing moves. [onPainted] follows each stroke
     * that changed what will be sliced. [paintPalette] colours each painted state.
     */
    paint: PaintBrush? = null,
    paintPalette: List<Color> = emptyList(),
    /** With several filaments, each filament's colour (filament 1 first): parts show in theirs. */
    filamentColours: List<Color> = emptyList(),
    /** Grows to erase everything painted of the brush's kind. */
    clearPaintRequest: Int = 0,
    /** Grows when the model's paint changed under the brush (undo): painting starts again from it. */
    paintRevision: Int = 0,
    /**
     * Shows the relief a texture bake of this object would make (by index), in
     * place of its parts, worked out again whenever [texturePreviewKey] changes;
     * null shows the parts as they are.
     */
    texturePreview: Int? = null,
    texturePreviewKey: Int = 0,
    /** A texture preview is being worked out (true), or is shown (false). */
    onTexturePreviewBusy: (Boolean) -> Unit = {},
    /**
     * Fingers place the texture instead of painting: one drags it across the
     * surface ([onTextureShift], screen px), two pinch its size ([onTextureScale])
     * and twist it ([onTextureTurn], degrees clockwise on screen).
     */
    placingTexture: Boolean = false,
    onTextureShift: (Offset) -> Unit = {},
    onTextureScale: (Float) -> Unit = {},
    onTextureTurn: (Float) -> Unit = {},
    onPainted: () -> Unit = {},
    /** Painting a new painted modifier: the first stroke made it, volume [Int] of the object. */
    onPaintedModifier: (Int) -> Unit = {},
    /**
     * Grows when a still of the plate is wanted (for a blurred backdrop, as a GL
     * surface can't be blurred): it arrives in [onSnapshot], [snapshotScale]
     * times the plate's size.
     */
    snapshotRequest: Int = 0,
    snapshotScale: Float = 0.5f,
    onSnapshot: (ImageBitmap) -> Unit = {},
    /**
     * Cutting with this plane, connectors and options: the plate shows the
     * plane, the cut face and the connectors, the object above the plane in
     * orange and below in blue. One finger orbits, two pan and zoom, a tap on
     * the plane reports where ([onCutPlaneTap]), and a handle at the plate's
     * edge drags the plane up or down ([onCutHeightDrag], mm). [onCutChecked]
     * gets the engine's checks of each cut shown.
     */
    cut: CutRequest? = null,
    /** Hide what is above the plane so its cut face shows, for placing connectors. */
    cutShowsFace: Boolean = false,
    onCutChecked: (CutCheck) -> Unit = {},
    onCutPlaneTap: (CutPlanePoint) -> Unit = {},
    onCutHeightDrag: (Double) -> Unit = {},
    /** Previewing Simplify: the result's wireframe over the object; [onSimplifyCounted] gets its triangles. */
    simplify: SimplifyTarget? = null,
    onSimplifyCounted: (SimplifyCounts) -> Unit = {},
    /**
     * Measuring: the picked features are drawn, a tap on a part reports a new
     * pick ([onMeasurePick]), one finger orbits and two pan and zoom.
     * [onMeasured] gets what the engine found for each request shown.
     */
    measure: MeasureRequest? = null,
    onMeasurePick: (FeaturePick) -> Unit = {},
    onMeasured: (MeasureOutcome) -> Unit = {},
    /**
     * Editing brim ears of [BrimEarsView.instance]: its outline on the bed and the
     * ears are drawn; a tap reports where it lands, snapped to the outline when
     * near it ([onBrimEarTap]).
     */
    brimEars: BrimEarsView? = null,
    onBrimEarTap: (BrimEarTap) -> Unit = {},
    /** Taps report the part surface they land on ([onSurfaceTap]), for placing text. */
    pickingSurface: Boolean = false,
    onSurfaceTap: (FeaturePick) -> Unit = {},
    /**
     * A text being edited (with [pickingSurface]): one finger on it slides it
     * over the surface, two twist it on the surface, and a Size handle at the
     * plate's edge scales it ([onTextResize], a factor). [onTextMoved] follows a
     * drag or twist.
     */
    editingText: EmbossTarget? = null,
    onTextMoved: () -> Unit = {},
    onTextResize: (Double) -> Unit = {},
    /**
     * The plate's prime tower: drawn on the bed (red when it meets an object);
     * a one-finger drag on it moves it, and [onWipeTowerMoved] gets its new corner.
     */
    wipeTower: WipeTower? = null,
    onWipeTowerMoved: (x: Double, y: Double) -> Unit = { _, _ -> },
    /**
     * With [preview]: how far through the top shown layer's moves to show, 0..1 (1:
     * the whole layer), read as it changes without recomposing. [onCurrentMove] gets
     * the move the print then ends at (null at the layer's end); a nozzle marks it.
     */
    movePosition: () -> Float = { 1f },
    onCurrentMove: (ToolpathPoint?) -> Unit = {},
    /**
     * With [preview], a tap reports the extrusion under it ([onToolpathTap], null on a
     * miss), marked on the plate while [toolpathPicked] holds.
     */
    onToolpathTap: (ToolpathPoint?) -> Unit = {},
    toolpathPicked: Boolean = false,
) {
    if (!EngineLibrary.isAvailable) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Text("The 3D view needs the native engine.", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    val context = LocalContext.current
    val entryPoint = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, ViewportEntryPoint::class.java)
    }
    val outline = remember(bed) {
        bed?.outline?.flatMap { (x, y) -> listOf(x.toFloat(), y.toFloat()) }?.toFloatArray()
    }
    val surface = remember { PlateSurfaceView(context) }
    val currentOnSnapshot by rememberUpdatedState(onSnapshot)
    val currentOnViewSettled by rememberUpdatedState(onViewSettled)
    LaunchedEffect(snapshotRequest) {
        if (snapshotRequest > 0) surface.snapshot(snapshotScale) { currentOnSnapshot(it.asImageBitmap()) }
    }
    val editable = project != null && preview == null && !locked
    val currentMovePosition by rememberUpdatedState(movePosition)
    val currentOnCurrentMove by rememberUpdatedState(onCurrentMove)
    val currentOnToolpathTap by rememberUpdatedState(onToolpathTap)
    val currentPreviewShown by rememberUpdatedState(preview != null)
    DisposableEffect(surface) {
        surface.onCurrentMove = { currentOnCurrentMove(it) }
        onDispose { surface.onCurrentMove = null }
    }
    LaunchedEffect(surface) {
        snapshotFlow { currentMovePosition() }.collect { surface.setMovePosition(it) }
    }
    LaunchedEffect(toolpathPicked) { if (!toolpathPicked) surface.clearToolpathPick() }
    val currentEditable by rememberUpdatedState(editable)
    val currentSelection by rememberUpdatedState(selection)
    val currentGroup by rememberUpdatedState(group)
    val currentOnTwoFingerTap by rememberUpdatedState(onTwoFingerTap)
    val currentOnThreeFingerTap by rememberUpdatedState(onThreeFingerTap)
    val currentOnSelectionToggle by rememberUpdatedState(onSelectionToggle)
    val currentOnSelectionChange by rememberUpdatedState(onSelectionChange)
    val currentOnPlateEdited by rememberUpdatedState(onPlateEdited)
    val currentLayOnFace by rememberUpdatedState(layOnFace)
    val currentOnLaidOnFace by rememberUpdatedState(onLaidOnFace)
    val currentVolume by rememberUpdatedState(highlightedVolume.takeIf { selection != null })
    val currentOnVolumeSelectionChange by rememberUpdatedState(onVolumeSelectionChange)
    val currentPaint by rememberUpdatedState(paint)
    val currentOnPainted by rememberUpdatedState(onPainted)
    val currentOnTexturePreviewBusy by rememberUpdatedState(onTexturePreviewBusy)
    val currentOnTextureShift by rememberUpdatedState(onTextureShift)
    val currentOnTextureScale by rememberUpdatedState(onTextureScale)
    val currentOnTextureTurn by rememberUpdatedState(onTextureTurn)
    val currentOnPaintedModifier by rememberUpdatedState(onPaintedModifier)
    val painting = paint != null && project != null && preview == null && selection != null
    // A drag on the tower moves it here at once; the engine's answer then replaces it.
    var towerDrag by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(wipeTower) { towerDrag = Offset.Zero }
    val shownTower = wipeTower?.let { it.copy(x = it.x + towerDrag.x, y = it.y + towerDrag.y) }
    val currentTower by rememberUpdatedState(shownTower)
    val currentOnWipeTowerMoved by rememberUpdatedState(onWipeTowerMoved)
    val towerGrab = remember { BooleanArray(1) }
    val towerArray = remember(shownTower, preview) {
        shownTower?.takeIf { preview == null }?.let {
            floatArrayOf(
                it.x.toFloat(), it.y.toFloat(), it.width.toFloat(), it.depth.toFloat(), it.height.toFloat(),
                it.brim.toFloat(), it.rotationDegrees.toFloat(), if (it.overlapsObjects) 1f else 0f,
            )
        } ?: FloatArray(0)
    }
    val filamentArray = remember(filamentColours) {
        filamentColours.flatMap { listOf(it.red, it.green, it.blue, it.alpha) }.toFloatArray()
    }
    val paletteArray = remember(paintPalette) {
        paintPalette.flatMap { listOf(it.red, it.green, it.blue, it.alpha) }.toFloatArray()
    }
    val cutting = cut != null && project != null && preview == null
    val currentOnCutChecked by rememberUpdatedState(onCutChecked)
    val currentOnCutPlaneTap by rememberUpdatedState(onCutPlaneTap)
    val currentOnCutHeightDrag by rememberUpdatedState(onCutHeightDrag)
    var cutCenter by remember { mutableStateOf<List<Double>?>(null) }
    val currentOnSimplifyCounted by rememberUpdatedState(onSimplifyCounted)
    val simplifying = simplify.takeIf { project != null && preview == null && !cutting }
    val measuring = measure.takeIf { project != null && preview == null && !cutting && simplifying == null }
    val editingEars = brimEars.takeIf { project != null && preview == null && !cutting && simplifying == null && measuring == null }
    val currentOnBrimEarTap by rememberUpdatedState(onBrimEarTap)
    val currentOnSurfaceTap by rememberUpdatedState(onSurfaceTap)
    // The tap handler below outlives these: read them through state.
    val currentEars by rememberUpdatedState(editingEars)
    val currentMeasuring by rememberUpdatedState(measuring != null)
    val surfaceTaps = pickingSurface && project != null && preview == null && !cutting && measuring == null
    val currentOnMeasurePick by rememberUpdatedState(onMeasurePick)
    val currentOnMeasured by rememberUpdatedState(onMeasured)
    // One tool's geometry over the plate at a time. The engine sections or
    // simplifies the object for every change: off the main thread.
    LaunchedEffect(cut.takeIf { cutting }, cutShowsFace, simplifying, measuring, editingEars, project, projectRevision) {
        val request = cut.takeIf { cutting }
        when {
            request != null -> {
                val checks = withContext(Dispatchers.Default) { surface.showCut(MeshToolsJson.encode(request), cutShowsFace) }
                checks?.let(MeshToolsJson::cutCheck)?.getOrNull()?.let { check ->
                    cutCenter = check.center
                    currentOnCutChecked(check)
                }
            }
            simplifying != null -> {
                cutCenter = null
                val counts = withContext(Dispatchers.Default) {
                    surface.showSimplify(simplifying.objectIndex, MeshToolsJson.encode(simplifying.volume, simplifying.settings))
                }
                counts?.let(MeshToolsJson::simplifyCounts)?.getOrNull()?.let(currentOnSimplifyCounted)
            }
            measuring != null -> {
                cutCenter = null
                val outcome = withContext(Dispatchers.Default) { surface.showMeasure(MeshToolsJson.encode(measuring)) }
                outcome?.let(MeshToolsJson::measureOutcome)?.getOrNull()?.let(currentOnMeasured)
            }
            editingEars != null -> {
                cutCenter = null
                withContext(Dispatchers.Default) {
                    surface.showBrimEars(
                        editingEars.instance.objectIndex,
                        editingEars.instance.instanceIndex,
                        ObjectToolsJson.encodeEars(editingEars.ears),
                        editingEars.selected ?: -1,
                    )
                }
            }
            else -> {
                cutCenter = null
                withContext(Dispatchers.Default) { surface.showCut(null) }
            }
        }
    }
    LaunchedEffect(clearPaintRequest) {
        if (clearPaintRequest > 0 && surface.isPainting && surface.clearPaintAndCommit()) currentOnPainted()
    }

    Box(modifier) {
        AndroidView(
            factory = { surface },
            update = { view ->
                view.setBed(outline, bed?.maxHeight?.toFloat() ?: 0f)
                view.setDark(darkScene)
                view.setFocus(focus?.left ?: 0f, focus?.top ?: 0f, focus?.right ?: 0f, focus?.bottom ?: 0f)
                view.setShowcase(showcase)
                view.setFilamentColours(filamentArray)
                view.setWipeTower(towerArray)
                view.setProject(project?.let(entryPoint.projectRegistry()::handleOf) ?: 0L, projectRevision, frameKey)
                view.setPreview(preview?.let(entryPoint.previewRegistry()::handleOf) ?: 0L, layers, coloring.nativeValue)
                view.setSelection(selection.takeIf { editable })
                view.setGroup(group.takeIf { editable && selection != null }.orEmpty())
                view.setHighlightedVolume(highlightedVolume.takeIf { editable && selection != null && paint == null && !cutting })
                view.setPainting(selection?.objectIndex.takeIf { painting }, paint?.kind.takeIf { painting }, paletteArray, paint?.target, paintRevision)
                view.onReliefBusy = { currentOnTexturePreviewBusy(it) }
                view.setTexturePreview(texturePreview, texturePreviewKey)
            },
            modifier = Modifier.fillMaxSize(),
        )
        val currentText by rememberUpdatedState(editingText)
        val currentOnTextMoved by rememberUpdatedState(onTextMoved)
        // Gestures are read here, above the GL view, so they stay in Compose.
        if (measuring != null || editingEars != null || surfaceTaps) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(surface) {
                        detectTapGestures(
                            onDoubleTap = { surface.fit() },
                            onTap = { position ->
                                val ears = currentEars
                                when {
                                    ears != null -> surface.brimEarPoint(
                                        ears.instance.objectIndex, ears.instance.instanceIndex, position.x, position.y, EAR_SNAP_MM,
                                    )?.let(ObjectToolsJson::earPoint)?.let { p ->
                                        currentOnBrimEarTap(BrimEarTap(p.bedX, p.bedY, p.x, p.y))
                                    }
                                    currentMeasuring -> surface.measurePick(position.x, position.y)
                                        ?.let(MeshToolsJson::featurePick)?.let(currentOnMeasurePick)
                                    else -> surface.measurePick(position.x, position.y)
                                        ?.let(MeshToolsJson::featurePick)?.let(currentOnSurfaceTap)
                                }
                            },
                        )
                    }
                    .pointerInput(surface) {
                        plateGestures(
                            onSettled = { currentOnViewSettled() },
                            grabsSelection = { position ->
                                val text = currentText
                                text != null && surface.embossHits(text, position.x, position.y)
                            },
                            onDrag = { _, to -> currentText?.let { surface.embossDrag(it, to.x, to.y) } ?: false },
                            onOrbit = { delta -> surface.orbit(delta.x, delta.y) },
                            onPan = { delta -> surface.pan(delta.x, delta.y) },
                            onZoom = { factor, focus -> surface.zoom(factor, focus.x, focus.y) },
                            onEdited = { currentOnTextMoved() },
                            onFingerTap = { fingers ->
                                when (fingers) {
                                    2 -> currentOnTwoFingerTap()
                                    3 -> currentOnThreeFingerTap()
                                }
                            },
                        )
                    },
            )
        } else if (cutting) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(surface) {
                        detectTapGestures(
                            onDoubleTap = { surface.fit() },
                            onTap = { position ->
                                surface.cutPointAt(position.x, position.y)?.let(MeshToolsJson::planePoint)?.let(currentOnCutPlaneTap)
                            },
                        )
                    }
                    .pointerInput(surface) {
                        plateGestures(
                            onSettled = { currentOnViewSettled() },
                            grabsSelection = { false },
                            onDrag = { _, _ -> false },
                            onOrbit = { delta -> surface.orbit(delta.x, delta.y) },
                            onPan = { delta -> surface.pan(delta.x, delta.y) },
                            onZoom = { factor, focus -> surface.zoom(factor, focus.x, focus.y) },
                            onEdited = {},
                        )
                    },
            )
            // The cut's height: a drum standing at the plate's right.
            HeightWheel(
                onChange = { dz -> currentOnCutHeightDrag(dz.toDouble()) },
                onSettled = {},
                modifier = Modifier.sideWheel(focus?.top ?: 0f, clearBottom, footInset, end = 8.dp + endInset),
            )
        } else if (painting && placingTexture) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(surface) { detectTapGestures(onDoubleTap = { surface.fit() }) }
                    .pointerInput(surface) {
                        textureGestures(
                            onShift = { currentOnTextureShift(it) },
                            onScale = { currentOnTextureScale(it) },
                            onTurn = { currentOnTextureTurn(it) },
                            onFingerTap = { fingers ->
                                when (fingers) {
                                    2 -> currentOnTwoFingerTap()
                                    3 -> currentOnThreeFingerTap()
                                }
                            },
                        )
                    },
            )
        } else if (painting) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(surface) {
                        paintGestures(
                            onPaint = { position, start ->
                                val brush = currentPaint
                                brush != null && surface.paintAt(position.x, position.y, start, brush)
                            },
                            onOrbit = { delta -> surface.orbit(delta.x, delta.y) },
                            onZoom = { factor, focus -> surface.zoom(factor, focus.x, focus.y) },
                            onFingerTap = { fingers ->
                                when (fingers) {
                                    2 -> currentOnTwoFingerTap()
                                    3 -> currentOnThreeFingerTap()
                                }
                            },
                            onStrokeEnd = {
                                if (surface.commitPaint()) currentOnPainted()
                                val brush = currentPaint
                                if (brush?.kind == PaintKind.PAINTED_MODIFIER && brush.modifier == null) {
                                    surface.paintedModifier()?.let(currentOnPaintedModifier)
                                }
                            },
                        )
                    },
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(surface) {
                        detectTapGestures(
                            onDoubleTap = { surface.fit() },
                            onLongPress = { position ->
                                if (currentEditable && !currentLayOnFace) surface.pick(position.x, position.y)?.let(currentOnSelectionToggle)
                            },
                            onTap = { position ->
                                when {
                                    currentPreviewShown -> surface.pickToolpath(position.x, position.y) { currentOnToolpathTap(it) }
                                    !currentEditable -> Unit
                                    currentLayOnFace -> surface.layOnFace(position.x, position.y)?.let(currentOnLaidOnFace)
                                    else -> {
                                        val hit = surface.pickVolume(position.x, position.y)
                                        val pickingVolumes = currentVolume != null && hit?.instance == currentSelection
                                        when {
                                            hit == null -> {
                                                currentOnSelectionChange(null)
                                                currentOnVolumeSelectionChange(null, null)
                                            }
                                            !hit.isPart || pickingVolumes -> {
                                                currentOnSelectionChange(hit.instance)
                                                currentOnVolumeSelectionChange(hit.instance, hit.volume)
                                            }
                                            else -> {
                                                currentOnSelectionChange(hit.instance)
                                                currentOnVolumeSelectionChange(hit.instance, null)
                                            }
                                        }
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(surface) {
                        plateGestures(
                            onSettled = { currentOnViewSettled() },
                            grabsSelection = { position ->
                                val selected = currentSelection
                                val volume = currentVolume
                                towerGrab[0] = currentEditable && currentTower?.let { tower ->
                                    surface.bedPoint(position.x, position.y)?.let { tower.holds(it) }
                                } == true
                                when {
                                    towerGrab[0] -> true
                                    !currentEditable || selected == null -> false
                                    volume != null -> surface.pickVolume(position.x, position.y)
                                        .let { it?.instance == selected && it.volume == volume }
                                    else -> surface.pick(position.x, position.y).let { it == selected || it in currentGroup }
                                }
                            },
                            onDrag = { from, to ->
                                if (towerGrab[0]) {
                                    val a = surface.bedPoint(from.x, from.y)
                                    val b = surface.bedPoint(to.x, to.y)
                                    if (a != null && b != null) towerDrag += b - a
                                    a != null && b != null
                                } else if (currentVolume != null) {
                                    surface.moveVolume(from.x, from.y, to.x, to.y)
                                } else {
                                    surface.moveSelection(from.x, from.y, to.x, to.y)
                                }
                            },
                            onOrbit = { delta -> surface.orbit(delta.x, delta.y) },
                            onPan = { delta -> surface.pan(delta.x, delta.y) },
                            onZoom = { factor, focus -> surface.zoom(factor, focus.x, focus.y) },
                            onEdited = {
                                if (towerGrab[0]) {
                                    currentTower?.let { currentOnWipeTowerMoved(it.x, it.y) }
                                } else {
                                    currentOnPlateEdited()
                                }
                            },
                            onFingerTap = { fingers ->
                                when (fingers) {
                                    2 -> currentOnTwoFingerTap()
                                    3 -> currentOnThreeFingerTap()
                                }
                            },
                        )
                    },
            )
        }
        // The wheel for the text or the selected object: in the host's slot, or along the plate's foot.
        var sizing by rememberSaveable { mutableStateOf(false) }
        val textWheel: @Composable (Modifier) -> Unit = { wheelModifier ->
            // One wheel for the text, turning it or sizing it: the switch above says which.
            Column(wheelModifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextWheelSwitch(sizing = sizing, onSizing = { sizing = it })
                GlassSurface(shape = Facets.ExtraLarge, blur = false, modifier = Modifier.fillMaxWidth()) {
                    // A fresh wheel for each: turned by degrees from where it was, sized by percent of it.
                    key(sizing) {
                        if (sizing) {
                            // Shown live by stretching the text; the new size is handed on (and the
                            // text made anew at it) once the wheel stops.
                            val startMm = remember { textSizeMm }
                            var shown by remember { mutableDoubleStateOf(100.0) }
                            var committed by remember { mutableDoubleStateOf(100.0) }
                            ValueWheel(
                                base = 100.0,
                                onChange = { from, to ->
                                    shown = to
                                    if (from > 0) currentText?.let { surface.embossStretch(it, (to / from).toFloat()) }
                                },
                                onSettled = {
                                    if (shown != committed && committed > 0) {
                                        onTextResize(shown / committed)
                                        committed = shown
                                    }
                                },
                                format = { "${it.roundToInt()} %" },
                                detail = { percent -> startMm?.let { millimetres(it * percent / 100) } },
                                labelEvery = 25,
                                range = 5.0..2000.0,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        } else {
                            ValueWheel(
                                base = 0.0,
                                onChange = { from, to ->
                                    currentText?.let { surface.embossRotate(it, ((to - from) * PI / 180).toFloat()) }
                                },
                                onSettled = { currentOnTextMoved() },
                                format = { "${it.roundToInt()}°" },
                                labelEvery = 15,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
        val objectWheel: @Composable (Modifier) -> Unit = { wheelModifier ->
            // Turning and sizing: a thumbwheel.
            TransformWheel(
                mode = handleMode,
                transform = handleTransform,
                surface = surface,
                onEdited = { currentOnPlateEdited() },
                axisColours = AXIS_COLORS,
                modifier = wheelModifier,
            )
        }
        val wheel = when {
            editingText != null && surfaceTaps && preview == null -> textWheel
            // The handles work on one object; a multi-selection moves and turns by touch.
            editable && selection != null && group.isEmpty() && !painting && !cutting && measuring == null && editingEars == null &&
                !surfaceTaps && (handleMode == HandleMode.ROTATE || handleMode == HandleMode.SCALE) -> objectWheel
            else -> null
        }
        if (wheelSlot != null) {
            SideEffect { wheelSlot.content = wheel }
            DisposableEffect(wheelSlot) { onDispose { wheelSlot.content = null } }
        } else {
            wheel?.invoke(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp + startInset, end = 12.dp + endInset, top = 12.dp, bottom = 12.dp + footInset)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth(),
            )
        }
        // Raising or lowering the picked part (a text, say): a drum standing at the plate's right,
        // like the wheels for turning and sizing.
        if (editable && selection != null && group.isEmpty() && !painting && !cutting && measuring == null && editingEars == null &&
            !surfaceTaps && handleMode == HandleMode.MOVE && highlightedVolume != null
        ) {
            HeightWheel(
                onChange = { dz -> surface.liftVolumeBy(dz) },
                onSettled = { currentOnPlateEdited() },
                modifier = Modifier.sideWheel(focus?.top ?: 0f, clearBottom, footInset, end = 8.dp + endInset),
            )
        }
    }
}

/**
 * Where a [PlateViewport] puts the wheel for turning and sizing, for its host to
 * show among its menus (null: no wheel now). The wheel takes the modifier given.
 */
@Stable
class WheelSlot {
    var content: (@Composable (Modifier) -> Unit)? by mutableStateOf(null)
        internal set
}


/** How far from an object's outline a tap still places a brim ear on it, mm. */
private const val EAR_SNAP_MM = 8f

/** Brim ears shown on the plate for an instance; [selected] is highlighted. */
data class BrimEarsView(val instance: InstanceRef, val ears: List<BrimEar>, val selected: Int? = null)

/**
 * A tap while editing brim ears: where it lands on the bed ([bedX], [bedY]) and
 * the nearest point of the object's outline ([x], [y]) when it is near it.
 */
data class BrimEarTap(val bedX: Double, val bedY: Double, val x: Double?, val y: Double?)

/** The desktop's axis colours: X red, Y green, Z blue. */
private val AXIS_COLORS = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5))

/** Doubling for a drag of about 140 dp up, halving for 140 dp down. */

/**
 * A thumbwheel standing upright for a height, as the turning and sizing wheels
 * lie flat: pushed up it raises, pulled down it lowers, in tenths of a mm (a
 * firmer click each whole mm), the change so far written above it. [onChange]
 * gets each step's change in mm.
 */
@Composable
private fun HeightWheel(onChange: (Float) -> Unit, onSettled: () -> Unit, modifier: Modifier) {
    GlassSurface(shape = Facets.Large, blur = false, modifier = modifier) {
        ValueWheel(
            base = 0.0,
            onChange = { from, to -> onChange((to - from).toFloat()) },
            onSettled = onSettled,
            format = { String.format(Locale.ROOT, "%+.1f mm", it) },
            accent = AXIS_COLORS[2],
            step = 0.1,
            majorEvery = 10,
            vertical = true,
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 10.dp),
        )
    }
}

/**
 * Stands a side wheel at the plate's right, [end] in: below the top row of
 * buttons ([top]: where the plate's clear part starts, px) and above the
 * menus at its foot ([clearBottom], else [foot] above the bottom), centred in
 * that span, no taller than [SIDE_WHEEL_HEIGHT]. Read as it's laid out, so it
 * rises with the menus as they open and comes back down as they close; with
 * too little room it isn't shown.
 */
private fun Modifier.sideWheel(top: Float, clearBottom: (() -> Float)?, foot: Dp, end: Dp): Modifier = layout { measurable, constraints ->
    val above = top + SIDE_WHEEL_TOP_GAP.toPx()
    val bottomEdge = clearBottom?.invoke()?.takeIf { !it.isNaN() } ?: (constraints.maxHeight - foot.toPx())
    val below = bottomEdge - SIDE_WHEEL_GAP.toPx()
    val span = below - above
    val height = minOf(span, SIDE_WHEEL_HEIGHT.toPx()).roundToInt()
    val width = SIDE_WHEEL_WIDTH.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(width, height.coerceAtLeast(0)))
    layout(constraints.maxWidth, constraints.maxHeight) {
        if (height >= SIDE_WHEEL_MIN_HEIGHT.toPx()) {
            placeable.place(constraints.maxWidth - width - end.roundToPx(), (above + (span - height) / 2f).roundToInt())
        }
    }
}

/** A side wheel's size, its least height to be shown, and its gaps to the top buttons and the menus. */
private val SIDE_WHEEL_WIDTH = 76.dp
private val SIDE_WHEEL_HEIGHT = 280.dp
private val SIDE_WHEEL_MIN_HEIGHT = 140.dp
private val SIDE_WHEEL_TOP_GAP = 72.dp
private val SIDE_WHEEL_GAP = 12.dp

/**
 * Painting: one finger paints from where it lands ([onPaint] gets each point and
 * whether a stroke starts there; [onStrokeEnd] follows a stroke that painted);
 * once a second finger joins, the gesture moves the camera instead: dragging
 * orbits, pinching zooms.
 */
private suspend fun PointerInputScope.paintGestures(
    onPaint: (Offset, start: Boolean) -> Boolean,
    onOrbit: (Offset) -> Unit,
    onZoom: (Float, Offset) -> Unit,
    onStrokeEnd: () -> Unit,
    /** A quick tap of two or more fingers: how many. */
    onFingerTap: (Int) -> Unit = {},
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // The first dab waits for the finger to move or lift, so the first finger
        // of a two-finger gesture paints nothing.
        var started = false
        var painted = false
        var camera = false
        var fingers = 1
        var travel = 0f
        var lastUptime = down.uptimeMillis
        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            fingers = maxOf(fingers, pressed.size)
            travel += event.changes.sumOf { it.positionChange().getDistance().toDouble() }.toFloat()
            lastUptime = event.changes.maxOf { it.uptimeMillis }
            if (pressed.size >= 2) camera = true
            if (camera) {
                if (pressed.size >= 2) {
                    val pan = event.calculatePan()
                    val zoom = event.calculateZoom()
                    if (pan != Offset.Zero) onOrbit(pan)
                    if (zoom != 1f) onZoom(zoom, event.calculateCentroid(useCurrent = true))
                }
            } else {
                val change = pressed.firstOrNull()
                if (change != null && change.positionChange() != Offset.Zero) {
                    if (!started) {
                        painted = onPaint(down.position, true)
                        started = true
                    }
                    painted = onPaint(change.position, false) || painted
                }
            }
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        // A single tap paints a dab where it landed.
        if (!camera && !started) painted = onPaint(down.position, true)
        if (painted) onStrokeEnd()
        val quick = lastUptime - down.uptimeMillis < FINGER_TAP_MILLIS
        if (camera && fingers >= 2 && quick && travel < FINGER_TAP_TRAVEL_DP * density * fingers) onFingerTap(fingers)
    }
}

/**
 * Placing a texture: one finger shifts it, two pinch its size and twist it. The
 * camera stays put; a quick tap of two or more fingers is [onFingerTap].
 */
private suspend fun PointerInputScope.textureGestures(
    onShift: (Offset) -> Unit,
    onScale: (Float) -> Unit,
    onTurn: (Float) -> Unit,
    onFingerTap: (Int) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var fingers = 1
        var travel = 0f
        var lastUptime = down.uptimeMillis
        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            fingers = maxOf(fingers, pressed.size)
            travel += event.changes.sumOf { it.positionChange().getDistance().toDouble() }.toFloat()
            lastUptime = event.changes.maxOf { it.uptimeMillis }
            if (pressed.size >= 2) {
                val zoom = event.calculateZoom()
                val turn = event.calculateRotation()
                if (zoom != 1f) onScale(zoom)
                if (turn != 0f) onTurn(turn)
            } else if (fingers == 1) {
                // One finger all along: a drag (once the second lifts, nothing until all are up).
                val change = pressed.firstOrNull()?.positionChange()
                if (change != null && change != Offset.Zero) onShift(change)
            }
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        val quick = lastUptime - down.uptimeMillis < FINGER_TAP_MILLIS
        if (fingers >= 2 && quick && travel < FINGER_TAP_TRAVEL_DP * density * fingers) onFingerTap(fingers)
    }
}

/**
 * One finger orbits, or drags the selection when it starts on it ([grabsSelection]);
 * two or more pan and pinch-zoom, nothing else: a twist of the fingers while
 * pinching turns nothing (turning is the rotate wheel's). [onDrag] returns
 * whether it changed the plate; [onEdited] follows a gesture that did.
 */
private suspend fun PointerInputScope.plateGestures(
    grabsSelection: (Offset) -> Boolean,
    onDrag: (from: Offset, to: Offset) -> Boolean,
    onOrbit: (Offset) -> Unit,
    onPan: (Offset) -> Unit,
    onZoom: (Float, Offset) -> Unit,
    onEdited: () -> Unit,
    /** A quick tap of two or more fingers that hardly moved: how many. */
    onFingerTap: (Int) -> Unit = {},
    /** After every gesture, once the fingers are off: the view (or the plate) may have changed. */
    onSettled: () -> Unit = {},
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val dragging = grabsSelection(down.position)
        var edited = false
        var fingers = 1
        var travel = 0f
        var lastUptime = down.uptimeMillis
        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            // Lifting fingers mid-gesture must not turn a pinch into an orbit or a drag.
            fingers = maxOf(fingers, pressed.size)
            travel += event.changes.sumOf { it.positionChange().getDistance().toDouble() }.toFloat()
            lastUptime = event.changes.maxOf { it.uptimeMillis }
            when {
                pressed.size == 1 && fingers == 1 -> {
                    val change = pressed[0]
                    val delta = change.positionChange()
                    if (delta != Offset.Zero) {
                        if (dragging) {
                            edited = onDrag(change.previousPosition, change.position) || edited
                        } else {
                            onOrbit(delta)
                        }
                        change.consume()
                    }
                }
                pressed.size >= 2 -> {
                    val pan = event.calculatePan()
                    val zoom = event.calculateZoom()
                    if (pan != Offset.Zero) onPan(pan)
                    if (zoom != 1f) onZoom(zoom, event.calculateCentroid(useCurrent = true))
                    event.changes.forEach { it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
        if (edited) onEdited()
        val quick = lastUptime - down.uptimeMillis < FINGER_TAP_MILLIS
        if (!edited && fingers >= 2 && quick && travel < FINGER_TAP_TRAVEL_DP * density * fingers) onFingerTap(fingers)
        onSettled()
    }
}

/** How long and how far (per finger) a multi-finger tap may last and move. */
private const val FINGER_TAP_MILLIS = 300L
private const val FINGER_TAP_TRAVEL_DP = 12f

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ViewportEntryPoint {
    fun projectRegistry(): NativeProjectRegistry

    fun previewRegistry(): NativePreviewRegistry
}

/** Whether bed point [p] (mm) is on the tower or its brim, turned as it is. */
private fun WipeTower.holds(p: Offset): Boolean {
    val a = rotationDegrees * PI / 180
    val dx = p.x - x
    val dy = p.y - y
    val u = dx * cos(a) + dy * sin(a)
    val v = -dx * sin(a) + dy * cos(a)
    val reach = brim + TOWER_REACH_MM
    return u >= -reach && u <= width + reach && v >= -reach && v <= depth + reach
}

/** How far around the tower a finger still grabs it, mm. */
private const val TOWER_REACH_MM = 3.0

/** Which the text's wheel does: turn (↻) or size (⇕), side by side on a glass pill. */
@Composable
private fun TextWheelSwitch(sizing: Boolean, onSizing: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    GlassSurface(shape = OctagonShape, blur = false, modifier = modifier) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((size, symbol, label) in listOf(Triple(false, "↻", "Turn"), Triple(true, "⇕", "Size"))) {
                val chosen = sizing == size
                GlassSurface(
                    shape = OctagonShape,
                    blur = false,
                    tint = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent,
                    onClick = { onSizing(size) },
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val colour = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        Text(symbol, color = colour, style = MaterialTheme.typography.titleMedium)
                        Text(label, color = colour, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

/** A length in mm, to a tenth. */
internal fun millimetres(mm: Double): String = String.format(java.util.Locale.ROOT, "%.1f mm", mm)
