package com.orcamobile.core.viewport

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.PixelCopy
import androidx.compose.ui.geometry.Offset
import com.orcamobile.core.engine.EngineLibrary
import com.orcamobile.core.engine.TexturePreviews
import com.orcamobile.core.model.EmbossTarget
import com.orcamobile.core.model.InstanceRef
import com.orcamobile.core.model.PaintBrush
import com.orcamobile.core.model.PaintKind
import com.orcamobile.core.model.ToolpathPoint
import com.orcamobile.core.viewport.jni.NativeViewport
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10

/**
 * The GL surface the native viewport draws into. Renders only when something
 * changed (a gesture, a new scene). Gestures are handled by the Compose layer
 * above it (see PlateViewport).
 *
 * The native viewport exists while the view is attached: it is created on
 * attach and destroyed on detach, after GLSurfaceView has stopped its render
 * thread, so no frame can touch a destroyed viewport.
 */
@SuppressLint("ViewConstructor")
internal class PlateSurfaceView(context: Context) : GLSurfaceView(context) {

    /** Native viewport handle; 0 while detached. Read on the GL thread. */
    @Volatile
    private var handle = 0L
    @Volatile
    private var dark = false
    private var focus = FloatArray(4)
    private var showcase: Int? = null

    private var bed: FloatArray? = null
    private var bedHeight = 0f
    private var projectHandle = 0L
    private var projectRevision = 0
    private var previewHandle = 0L
    private var layerRange: IntRange? = null
    private var coloring = 0
    private var movePosition = 1f

    /**
     * The move the shown toolpaths end at while the move position is short of its
     * layer's end; null once it's back at the end. Called on the main thread.
     */
    var onCurrentMove: ((ToolpathPoint?) -> Unit)? = null
    private var selection: InstanceRef? = null
    private var filamentColours = FloatArray(0)
    private var wipeTower = FloatArray(0)

    /** Wants the next frame as a picture; read and cleared on the GL thread. */
    @Volatile
    private var snapshotWanted: (() -> Unit)? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0

    /**
     * Draws a frame and hands it to [onReady] on the main thread, [scale] times
     * the surface's size: for a still to show (blurred) where a GL surface can't
     * be blurred. Copied by the system's compositor, scaled on the way
     * (PixelCopy): the GL thread never stops to read the frame back, so the
     * plate keeps its frame rate.
     */
    fun snapshot(scale: Float, onReady: (Bitmap) -> Unit) {
        snapshotWanted = {
            // Once the frame is on screen (it's swapped after onDrawFrame): a frame later.
            post {
                postOnAnimation {
                    val w = (surfaceWidth * scale).toInt()
                    val h = (surfaceHeight * scale).toInt()
                    if (w <= 0 || h <= 0 || !holder.surface.isValid) return@postOnAnimation
                    val still = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(this, still, { result -> if (result == PixelCopy.SUCCESS) onReady(still) }, Handler(Looper.getMainLooper()))
                }
            }
        }
        requestRender()
    }

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(MultisampleConfigChooser())
        preserveEGLContextOnPause = true
        setRenderer(Renderer())
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onAttachedToWindow() {
        if (handle == 0L) {
            handle = NativeViewport.nativeCreate()
            bed?.let { NativeViewport.nativeSetBed(handle, it, bedHeight) }
            NativeViewport.nativeSetDark(handle, dark)
            NativeViewport.nativeSetFocus(handle, focus[0], focus[1], focus[2], focus[3])
            if (showcase != null) NativeViewport.nativeSetShowcase(handle, true)
            NativeViewport.nativeSetFilamentColours(handle, filamentColours)
            NativeViewport.nativeShowWipeTower(handle, wipeTower)
            if (projectHandle != 0L) showProjectOnGlThread(projectHandle)
            if (previewHandle != 0L) applyPreview()
            selection?.let { NativeViewport.nativeSetSelection(handle, it.objectIndex, it.instanceIndex) }
            if (group.isNotEmpty()) NativeViewport.nativeSetGroup(handle, groupPairs())
            cutJson?.let { json -> if (projectHandle != 0L) NativeViewport.nativeCutShow(handle, projectHandle, json, cutShowsFace) }
        }
        super.onAttachedToWindow()
        if (showcase != null) showcaseTicks.start()
    }

    override fun onDetachedFromWindow() {
        showcaseTicks.stop()
        removeCallbacks(cameraSettled)
        drawnLight = false
        super.onDetachedFromWindow() // stops and joins the GL thread
        stopPainting()
        stopRelief()
        synchronized(toolLock) {
            if (handle != 0L) {
                NativeViewport.nativeDestroy(handle)
                handle = 0L
            }
        }
    }

    /** Guards the viewport against mesh-tool calls from other threads while it is destroyed. */
    private val toolLock = Any()
    private var cutJson: String? = null
    private var cutShowsFace = false

    /**
     * Shows the cut [requestJson] (MeshToolsJson.encode) on the plate, or hides
     * it for null. Returns the engine's checks as JSON, or null when nothing is
     * shown. May run off the main thread.
     */
    fun showCut(requestJson: String?, showFace: Boolean = false): String? = synchronized(toolLock) {
        cutJson = requestJson
        cutShowsFace = showFace
        val h = handle
        val project = projectHandle
        if (h == 0L) return null
        val checks = if (requestJson == null || project == 0L) {
            NativeViewport.nativeCutHide(h)
            null
        } else {
            NativeViewport.nativeCutShow(h, project, requestJson, showFace)
        }
        requestRender()
        checks
    }

    /** Shows what simplifying would leave on object [objectIndex] as a wireframe; its counts as JSON. */
    fun showSimplify(objectIndex: Int, requestJson: String): String? = synchronized(toolLock) {
        cutJson = null
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return null
        val counts = NativeViewport.nativeSimplifyShow(h, project, objectIndex, requestJson)
        requestRender()
        counts
    }

    /** Shows the picked features and the distance between them; the outcome as JSON. */
    fun showMeasure(requestJson: String): String? = synchronized(toolLock) {
        cutJson = null
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return null
        val outcome = NativeViewport.nativeMeasureShow(h, project, requestJson)
        requestRender()
        outcome
    }

    /** Shows an object's outline on the bed and its brim ears (`[[x,y,r]]`), [selected] highlighted. */
    fun showBrimEars(objectIndex: Int, instanceIndex: Int, earsJson: String, selected: Int): Boolean = synchronized(toolLock) {
        cutJson = null
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return false
        NativeViewport.nativeBrimEarsShow(h, project, objectIndex, instanceIndex, earsJson, selected)
        requestRender()
        true
    }

    /** A screen point on the bed, snapped to the object's outline within [maxDistance] mm (JSON). */
    fun brimEarPoint(objectIndex: Int, instanceIndex: Int, x: Float, y: Float, maxDistance: Float): String? = synchronized(toolLock) {
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return null
        NativeViewport.nativeBrimEarPoint(h, project, objectIndex, instanceIndex, x, y, maxDistance)
    }

    /** The part surface under a screen point, as a feature pick (JSON, `{}` on a miss). */
    fun measurePick(x: Float, y: Float): String? {
        val h = handle
        return if (h == 0L) null else NativeViewport.nativeMeasurePick(h, x, y)
    }

    /** Where a screen point lands on the shown cut's plane, as JSON (`{}` on a miss). */
    fun cutPointAt(x: Float, y: Float): String? = synchronized(toolLock) {
        val json = cutJson ?: return null
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return null
        NativeViewport.nativeCutPointAt(h, project, json, x, y)
    }

    /** How far (mm) a vertical drag between two screen points moves [anchor] (world) up or down. */
    fun verticalDrag(anchor: List<Double>, x0: Float, y0: Float, x1: Float, y1: Float): Float? {
        val h = handle
        if (h == 0L || anchor.size < 3) return null
        return NativeViewport.nativeVerticalDrag(h, anchor[0].toFloat(), anchor[1].toFloat(), anchor[2].toFloat(), x0, y0, x1, y1)
            .takeIf { it.isFinite() }
    }

    /**
     * The part of the view not covered by menus (px, in the view; null: all of
     * it): the scene centres in it and is framed to it.
     */
    fun setFocus(left: Float, top: Float, right: Float, bottom: Float) {
        val next = floatArrayOf(left, top, right, bottom)
        if (next.contentEquals(focus)) return
        focus = next
        if (handle != 0L) {
            NativeViewport.nativeSetFocus(handle, left, top, right, bottom)
            requestRender()
        }
    }

    /**
     * The showcase: the parts printing up from the plate, the camera turning,
     * drawn every frame; [round] starts it over when it changes (null: off,
     * drawn only on change again).
     */
    fun setShowcase(round: Int?) {
        if (round == showcase) return
        val switched = (round == null) != (showcase == null)
        showcase = round
        // A new round starts over when its model arrives (the viewport restarts as its parts change).
        if (handle != 0L && switched) NativeViewport.nativeSetShowcase(handle, round != null)
        if (round != null && isAttachedToWindow) showcaseTicks.start() else showcaseTicks.stop()
        requestRender()
    }

    /**
     * The showcase's frames: one every other display frame on a 120 Hz screen
     * (60 a second, smooth for a slow print and turntable), so the plate behind
     * leaves the GPU to the interface in front, which keeps every frame.
     */
    private val showcaseTicks = object : Choreographer.FrameCallback {
        private var running = false
        private var last = 0L

        fun start() {
            if (running) return
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        }

        fun stop() {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (frameTimeNanos - last >= SHOWCASE_FRAME_NANOS) {
                last = frameTimeNanos
                requestRender()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** The build area by night (dark backdrop and floor) or by day. */
    fun setDark(dark: Boolean) {
        if (dark == this.dark) return
        this.dark = dark
        if (handle != 0L) {
            NativeViewport.nativeSetDark(handle, dark)
            requestRender()
        }
    }

    fun setBed(outline: FloatArray?, maxHeight: Float) {
        if (outline.contentEquals(bed) && maxHeight == bedHeight) return
        bed = outline
        bedHeight = maxHeight
        if (handle != 0L && outline != null) {
            NativeViewport.nativeSetBed(handle, outline, maxHeight)
            requestRender()
        }
    }

    /**
     * Shows the project with native handle [project], or clears the plate for 0.
     * A new [revision] redraws it after the engine moved its objects.
     */
    fun setProject(project: Long, revision: Int = 0, frameKey: Int = 0) {
        if (project == projectHandle && revision == projectRevision && frameKey == this.frameKey) return
        // Another project or plate: the camera frames what it shows; an edit keeps it.
        val frame = project != projectHandle || frameKey != this.frameKey
        projectHandle = project
        projectRevision = revision
        this.frameKey = frameKey
        if (handle != 0L) {
            if (frame) NativeViewport.nativeFrameNextParts(handle)
            showProjectOnGlThread(project)
        }
    }

    private var frameKey = 0

    /** Model parts in their filament's colour: r, g, b, a per filament, filament 1 first; empty for the plain colour. */
    fun setFilamentColours(rgba: FloatArray) {
        if (rgba.contentEquals(filamentColours)) return
        filamentColours = rgba
        if (handle != 0L) {
            NativeViewport.nativeSetFilamentColours(handle, rgba)
            requestRender()
        }
    }

    /** The prime tower: x, y, width, depth, height, brim, rotation, overlaps (0/1); empty hides it. */
    fun setWipeTower(tower: FloatArray) {
        if (tower.contentEquals(wipeTower)) return
        wipeTower = tower
        if (handle != 0L) {
            NativeViewport.nativeShowWipeTower(handle, tower)
            requestRender()
        }
    }

    /** Whether screen point (x, y) is on the text [target] (or near it). */
    fun embossHits(target: EmbossTarget, x: Float, y: Float): Boolean {
        val h = handle
        return h != 0L && NativeViewport.nativeEmbossHits(h, target.instance.objectIndex, target.instance.instanceIndex, target.volume, x, y)
    }

    /** Slides the text [target] onto the surface under (x, y); whether it moved. */
    fun embossDrag(target: EmbossTarget, x: Float, y: Float): Boolean = textEdit { h, project ->
        NativeViewport.nativeEmbossDrag(h, project, target.instance.objectIndex, target.instance.instanceIndex, target.volume, x, y)
    }

    /** Turns the text [target] on its surface; whether it turned. */
    fun embossRotate(target: EmbossTarget, radians: Float): Boolean = textEdit { h, project ->
        NativeViewport.nativeEmbossRotate(h, project, target.instance.objectIndex, target.instance.instanceIndex, target.volume, radians)
    }

    /** Stretches the text [target] in its plane by [factor] (its new size shown live); whether it did. */
    fun embossStretch(target: EmbossTarget, factor: Float): Boolean = textEdit { h, project ->
        NativeViewport.nativeEmbossStretch(h, project, target.instance.objectIndex, target.instance.instanceIndex, target.volume, factor)
    }

    /** Where screen point (x, y) meets the bed, mm. */
    fun bedPoint(x: Float, y: Float): Offset? {
        val h = handle
        if (h == 0L) return null
        val p = NativeViewport.nativeBedPoint(h, x, y) ?: return null
        return Offset(p[0], p[1])
    }

    /** Shows the toolpaths of the preview with native handle [preview] instead of the model; 0 hides them. */
    fun setPreview(preview: Long, layers: IntRange?, coloring: Int) {
        val previewChanged = preview != previewHandle
        if (!previewChanged && layers == layerRange && coloring == this.coloring) return
        // A layer slider being dragged: drawn light, as while the camera moves, until it stops.
        if (!previewChanged && layers != layerRange && coloring == this.coloring) drawLightly()
        previewHandle = preview
        layerRange = layers
        this.coloring = coloring
        if (handle != 0L) applyPreview(showToolpaths = previewChanged)
    }

    private fun applyPreview(showToolpaths: Boolean = true) {
        val h = handle
        if (showToolpaths) {
            if (previewHandle == 0L) NativeViewport.nativeClearToolpaths(h) else NativeViewport.nativeShowPreview(h, previewHandle)
        }
        NativeViewport.nativeSetColoring(h, coloring)
        layerRange?.let { NativeViewport.nativeSetLayerRange(h, it.first, it.last) }
        NativeViewport.nativeSetMovePosition(h, movePosition)
        requestRender()
    }

    /** How far through the top shown layer's moves to show, 0..1 (1: the whole layer). */
    fun setMovePosition(fraction: Float) {
        if (fraction == movePosition) return
        movePosition = fraction
        val h = handle
        if (h == 0L) return
        NativeViewport.nativeSetMovePosition(h, fraction)
        requestRender()
    }

    /**
     * The extrusion under a screen point, handed to [onResult] on the main thread (null
     * on a miss); it's marked on the plate until [clearToolpathPick] or the view changes.
     * Read on the GL thread, which owns the uploaded toolpaths.
     */
    fun pickToolpath(x: Float, y: Float, onResult: (ToolpathPoint?) -> Unit) {
        queueEvent {
            val h = handle
            val point = if (h == 0L) null else NativeViewport.nativePickToolpath(h, x, y)?.let(::toolpathPoint)
            post { onResult(point) }
        }
        requestRender()
    }

    fun clearToolpathPick() {
        val h = handle
        if (h == 0L) return
        NativeViewport.nativeClearToolpathPick(h)
        requestRender()
    }

    /** The instance under a screen point, if any. */
    fun pick(x: Float, y: Float): InstanceRef? {
        val h = handle
        if (h == 0L) return null
        val packed = NativeViewport.nativePick(h, x, y)
        if (packed < 0) return null
        return InstanceRef((packed ushr 32).toInt(), (packed and 0xFFFFFFFFL).toInt())
    }

    /** Lays the instance under the point on the side tapped; the instance, or null on a miss. */
    fun layOnFace(x: Float, y: Float): InstanceRef? {
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return null
        val packed = NativeViewport.nativeLayOnFace(h, project, x, y)
        if (packed < 0) return null
        requestRender()
        return InstanceRef((packed ushr 32).toInt(), (packed and 0xFFFFFFFFL).toInt())
    }

    private var highlightedVolume: Int? = null
    private var painting = 0L
    private data class PaintTarget(val project: Long, val objectIndex: Int, val kind: PaintKind, val target: Int?, val revision: Int)

    private var paintTarget: PaintTarget? = null

    /**
     * Paints [kind] on object [objectIndex] of the shown project from now on,
     * coloured by [palette] (r, g, b, a per state); null stops painting. [paintOn]
     * is what is shaped (PaintBrush.target): for a painted modifier the one
     * shaped (null: a new one), for a texture the layer's slot.
     */
    fun setPainting(objectIndex: Int?, kind: PaintKind?, palette: FloatArray, paintOn: Int? = null, revision: Int = 0) {
        val h = handle
        val target = if (objectIndex != null && kind != null && projectHandle != 0L) {
            PaintTarget(projectHandle, objectIndex, kind, paintOn.takeIf { kind == PaintKind.PAINTED_MODIFIER || kind == PaintKind.TEXTURE }, revision)
        } else {
            null
        }
        if (target == paintTarget) {
            if (h != 0L && target != null) NativeViewport.nativeSetPaintPalette(h, palette)
            return
        }
        // Only the revision changed: the model's paint changed under the brush (undo).
        // The session's strokes are already in the model, and writing them back
        // would undo the undo, so it is dropped as it is.
        val reread = target != null && paintTarget?.copy(revision = target.revision) == target
        stopPainting(commit = !reread)
        if (h == 0L || target == null) return
        NativeViewport.nativeSetPaintPalette(h, palette)
        painting = NativeViewport.nativePaintBegin(h, target.project, target.objectIndex, target.kind.nativeValue, target.target ?: -1)
        if (painting == 0L && target.target != null && target.kind == PaintKind.PAINTED_MODIFIER) {
            // The modifier is gone (undone): the next stroke makes a new one.
            painting = NativeViewport.nativePaintBegin(h, target.project, target.objectIndex, target.kind.nativeValue, -1)
        }
        if (painting != 0L) paintTarget = target
        requestRender()
    }

    fun paintAt(x: Float, y: Float, strokeStart: Boolean, brush: PaintBrush): Boolean {
        val h = handle
        if (h == 0L || painting == 0L) return false
        return NativeViewport.nativePaintAt(
            h, painting, x, y, strokeStart, brush.state, brush.tool.nativeValue, brush.radiusMm,
            brush.fillAngleDegrees, brush.overhangAngleDegrees ?: 0f,
        ).also { if (it) requestRender() }
    }

    val isPainting: Boolean get() = painting != 0L

    /** Erases the paint of this kind and keeps that; whether it changed what will be sliced. */
    fun clearPaintAndCommit(): Boolean {
        clearPaint()
        return commitPaint()
    }

    /** Keeps the paint in the model; whether it changed what will be sliced. */
    fun commitPaint(): Boolean = painting != 0L && NativeViewport.nativePaintCommit(painting)

    /** The painted modifier being shaped, once the first stroke made it. */
    fun paintedModifier(): Int? = painting.takeIf { it != 0L }?.let { NativeViewport.nativePaintTarget(it) }?.takeIf { it >= 0 }

    fun clearPaint() {
        val h = handle
        if (h == 0L || painting == 0L) return
        NativeViewport.nativePaintClear(h, painting)
        requestRender()
    }

    private fun stopPainting(commit: Boolean = true) {
        if (painting != 0L) {
            if (commit) NativeViewport.nativePaintCommit(painting)
            NativeViewport.nativePaintEnd(handle, painting)
            requestRender()
        }
        painting = 0L
        paintTarget = null
    }

    // --- texture relief preview ---------------------------------------------

    private data class ReliefRequest(val project: Long, val objectIndex: Int, val key: Int)

    /** What is wanted; read by the preview thread, set on the main thread. */
    @Volatile
    private var reliefRequest: ReliefRequest? = null
    private var reliefExecutor: ScheduledExecutorService? = null
    private var reliefFuture: ScheduledFuture<*>? = null
    private val reliefLock = Any()

    /** The running preview's stop token (under [reliefLock]); 0 when none runs. */
    private var reliefToken = 0L

    /** Told (on the main thread) when a preview starts being worked out, and when it is shown. */
    var onReliefBusy: (Boolean) -> Unit = {}

    /**
     * Shows the relief a texture bake of object [objectIndex] would make, in place
     * of its parts, worked out again whenever [key] changes (a stroke, a setting,
     * an undo); null shows the parts as they are. Edits in quick succession make
     * one preview: it starts once they rest, and a running one is stopped for a
     * newer one.
     */
    fun setTexturePreview(objectIndex: Int?, key: Int) {
        val request = if (objectIndex != null && projectHandle != 0L && EngineLibrary.isAvailable) ReliefRequest(projectHandle, objectIndex, key) else null
        if (request == reliefRequest) return
        reliefRequest = request
        reliefFuture?.cancel(false)
        synchronized(reliefLock) { if (reliefToken != 0L) TexturePreviews.stop(reliefToken) }
        if (request == null) {
            synchronized(toolLock) { if (handle != 0L) NativeViewport.nativeTexturePreviewClear(handle) }
            requestRender()
            onReliefBusy(false)
            return
        }
        onReliefBusy(true)
        val executor = reliefExecutor ?: Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "texture-preview").apply { isDaemon = true } }
            .also { reliefExecutor = it }
        reliefFuture = executor.schedule({ runRelief(request) }, RELIEF_DEBOUNCE_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** On the preview thread. */
    private fun runRelief(request: ReliefRequest) {
        if (request != reliefRequest) return
        val token = TexturePreviews.newToken()
        synchronized(reliefLock) { reliefToken = token }
        val preview = try {
            TexturePreviews.compute(request.project, request.objectIndex, token)
        } finally {
            synchronized(reliefLock) {
                reliefToken = 0L
                TexturePreviews.release(token)
            }
        }
        // Stopped: a newer one is on its way, and what is shown stays until then.
        if (preview == 0L) return
        try {
            if (request == reliefRequest) {
                synchronized(toolLock) { if (handle != 0L) NativeViewport.nativeTexturePreviewShow(handle, preview) }
                requestRender()
            }
        } finally {
            TexturePreviews.free(preview)
        }
        post { if (request == reliefRequest) onReliefBusy(false) }
    }

    private fun stopRelief() {
        reliefRequest = null
        reliefFuture?.cancel(false)
        synchronized(reliefLock) { if (reliefToken != 0L) TexturePreviews.stop(reliefToken) }
        reliefExecutor?.let { executor ->
            executor.shutdown()
            // The engine stops at its next step; the project must outlive it.
            runCatching { executor.awaitTermination(RELIEF_STOP_WAIT_MILLIS, TimeUnit.MILLISECONDS) }
        }
        reliefExecutor = null
    }

    /** The volume under a point: its instance, its index in the object, and whether it is a part. */
    fun pickVolume(x: Float, y: Float): VolumeHit? {
        val h = handle
        if (h == 0L) return null
        val hit = NativeViewport.nativePickVolume(h, x, y) ?: return null
        return VolumeHit(InstanceRef(hit[0], hit[1]), hit[2], isPart = hit[3] == 0)
    }

    fun moveVolume(x0: Float, y0: Float, x1: Float, y1: Float): Boolean =
        volumeEdit { h, project -> NativeViewport.nativeMoveVolume(h, project, x0, y0, x1, y1) }

    fun liftVolume(x0: Float, y0: Float, x1: Float, y1: Float): Boolean =
        volumeEdit { h, project -> NativeViewport.nativeLiftVolume(h, project, x0, y0, x1, y1) }

    /** Raises (negative: lowers) the picked volume by [mm]. */
    fun liftVolumeBy(mm: Float): Boolean = volumeEdit { h, project -> NativeViewport.nativeLiftVolumeBy(h, project, mm) }

    fun rotateVolume(radians: Float): Boolean = volumeEdit { h, project -> NativeViewport.nativeRotateVolume(h, project, radians) }

    /** Turns the picked volume, or the selected object without one, about a world axis (0 X, 1 Y, 2 Z). */
    fun rotateAbout(axis: Int, radians: Float): Boolean =
        if (highlightedVolume != null) {
            volumeEdit { h, project -> NativeViewport.nativeRotateVolumeAxis(h, project, axis, radians) }
        } else {
            edit { h, project -> NativeViewport.nativeRotateSelectionAxis(h, project, axis, radians) }
        }

    /** Grows the picked volume, or the selected object without one, along an axis (-1: all three). */
    fun scaleAlong(axis: Int, factor: Float): Boolean =
        if (highlightedVolume != null) {
            volumeEdit { h, project -> NativeViewport.nativeScaleVolume(h, project, axis, factor) }
        } else {
            edit { h, project -> NativeViewport.nativeScaleSelection(h, project, axis, factor) }
        }

    private inline fun volumeEdit(action: (Long, Long) -> Boolean): Boolean {
        if (highlightedVolume == null) return false
        return edit(action)
    }

    fun setHighlightedVolume(volume: Int?) {
        if (volume == highlightedVolume) return
        highlightedVolume = volume
        gesture { NativeViewport.nativeHighlightVolume(it, volume ?: -1) }
    }

    fun setSelection(ref: InstanceRef?) {
        if (ref == selection) return
        selection = ref
        gesture { NativeViewport.nativeSetSelection(it, ref?.objectIndex ?: -1, ref?.instanceIndex ?: 0) }
    }

    private var group: List<InstanceRef> = emptyList()

    /** Other instances selected with the selection (a multi-selection). */
    fun setGroup(refs: List<InstanceRef>) {
        if (refs == group) return
        group = refs
        gesture { NativeViewport.nativeSetGroup(it, groupPairs()) }
    }

    private fun groupPairs(): IntArray = group.flatMap { listOf(it.objectIndex, it.instanceIndex) }.toIntArray()

    /** Drags the selected instance with a finger moving between two screen points. */
    fun moveSelection(x0: Float, y0: Float, x1: Float, y1: Float): Boolean =
        edit { h, project -> NativeViewport.nativeMoveSelection(h, project, x0, y0, x1, y1) }

    fun rotateSelection(radians: Float): Boolean = edit { h, project -> NativeViewport.nativeRotateSelection(h, project, radians) }

    /** As [edit], for a text: it needs no selected object. */
    private inline fun textEdit(action: (Long, Long) -> Boolean): Boolean {
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L) return false
        return action(h, project).also { if (it) requestRender() }
    }

    private inline fun edit(action: (Long, Long) -> Boolean): Boolean {
        val h = handle
        val project = projectHandle
        if (h == 0L || project == 0L || selection == null) return false
        return action(h, project).also { if (it) requestRender() }
    }

    fun orbit(dx: Float, dy: Float) = gesture(moves = true) { NativeViewport.nativeOrbit(it, dx, dy) }

    fun pan(dx: Float, dy: Float) = gesture(moves = true) { NativeViewport.nativePan(it, dx, dy) }

    fun zoom(factor: Float, focusX: Float, focusY: Float) = gesture(moves = true) { NativeViewport.nativeZoom(it, factor, focusX, focusY) }

    fun fit() = gesture { NativeViewport.nativeFit(it) }

    private var drawnLight = false

    /** Nothing has moved for a moment: the toolpaths are drawn whole again. */
    private val cameraSettled = Runnable {
        drawnLight = false
        val h = handle
        if (h != 0L) {
            NativeViewport.nativeSetCameraMoving(h, false)
            requestRender()
        }
    }

    /**
     * Big prints' toolpaths are drawn light (their outside, as lines) while the camera or the
     * layers shown change, so the plate keeps up with the finger; whole again a moment after the
     * last change.
     */
    private fun drawLightly() {
        val h = handle
        if (h == 0L) return
        if (!drawnLight) {
            drawnLight = true
            NativeViewport.nativeSetCameraMoving(h, true)
        }
        removeCallbacks(cameraSettled)
        postDelayed(cameraSettled, CAMERA_SETTLE_MILLIS)
    }

    private inline fun gesture(moves: Boolean = false, action: (Long) -> Unit) {
        val h = handle
        if (h == 0L) return
        if (moves) drawLightly()
        action(h)
        requestRender()
    }

    // Building the render mesh walks every triangle; keep it off the UI thread.
    private fun showProjectOnGlThread(project: Long) {
        queueEvent {
            val h = handle
            if (h == 0L) return@queueEvent
            if (project == 0L) NativeViewport.nativeClearMesh(h) else NativeViewport.nativeShowProject(h, project)
        }
        requestRender()
    }

    private inner class Renderer : GLSurfaceView.Renderer {
        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            handle.takeIf { it != 0L }?.let(NativeViewport::nativeSurfaceCreated)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceWidth = width
            surfaceHeight = height
            handle.takeIf { it != 0L }?.let { NativeViewport.nativeSurfaceChanged(it, width, height) }
        }

        override fun onDrawFrame(gl: GL10?) {
            val h = handle
            if (h != 0L) {
                NativeViewport.nativeDraw(h)
                // The move slider's point, when the frame changed it.
                NativeViewport.nativeTakeCurrentMove(h)?.let { values ->
                    val move = toolpathPoint(values)
                    post { onCurrentMove?.invoke(move) }
                }
            }
            snapshotWanted?.let { copy ->
                snapshotWanted = null
                copy()
            }
        }
    }

    /** RGBA8 + depth 24 with 4x MSAA when available, otherwise without. */
    private class MultisampleConfigChooser : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig =
            choose(egl, display, samples = 4) ?: choose(egl, display, samples = 0)
                ?: error("No EGL config with RGBA8 and a depth buffer")

        private fun choose(egl: EGL10, display: EGLDisplay, samples: Int): EGLConfig? {
            val attributes = intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0,
                EGL10.EGL_SAMPLES, samples,
                EGL10.EGL_NONE,
            )
            val count = IntArray(1)
            val configs = arrayOfNulls<EGLConfig>(1)
            return if (egl.eglChooseConfig(display, attributes, configs, 1, count) && count[0] > 0) configs[0] else null
        }

        private companion object {
            const val EGL_OPENGL_ES3_BIT = 0x40
        }
    }
}

/** Edits within this of each other make one texture preview. */
private const val RELIEF_DEBOUNCE_MILLIS = 250L

/** How long leaving the plate waits for a stopped preview to let go of the project. */
private const val RELIEF_STOP_WAIT_MILLIS = 2_000L

/** A volume hit on the plate: [volume] is its index in the instance's object. */
data class VolumeHit(val instance: InstanceRef, val volume: Int, val isPart: Boolean)

/** What the handles at the plate's edge do (the desktop's move, rotate and scale gizmos). */
enum class HandleMode { MOVE, ROTATE, SCALE }

/** The showcase draws at most this often: 60 a second (a little under 1/60 s, for a 120 Hz clock's jitter). */
private const val SHOWCASE_FRAME_NANOS = 15_000_000L

/** How long after the last camera move the toolpaths are drawn whole again. */
private const val CAMERA_SETTLE_MILLIS = 160L
