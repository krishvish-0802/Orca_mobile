package com.orcamobile.core.engine.jni

/**
 * JNI surface of `liborca_engine.so` (native/bridge/jni/OrcaEngineJni.cpp).
 *
 * Kept deliberately small: calls that can fail return JSON, which
 * [com.orcamobile.core.engine.EngineJson] decodes, so changing a result shape
 * never means changing a JNI signature. Only [NativeSlicingEngine][com.orcamobile.core.engine.NativeSlicingEngine]
 * calls into this object.
 */
internal object NativeEngine {
    private const val LIBRARY = "orca_engine"

    /** Null when loaded; otherwise why the library could not be loaded. */
    val loadError: String? = try {
        System.loadLibrary(LIBRARY)
        null
    } catch (e: UnsatisfiedLinkError) {
        e.message ?: "lib$LIBRARY.so could not be loaded"
    }

    @JvmStatic external fun nativeEngineInfoJson(): String

    @JvmStatic external fun nativeInitialize(resourcesDir: String, dataDir: String, tempDir: String, logLevel: Int)

    /** JSON array of vendor ids, or `{"error": ...}`. */
    @JvmStatic external fun nativeListVendors(): String

    /** JSON array of printer preset names, or `{"error": ...}`. */
    @JvmStatic external fun nativeListPrinters(vendor: String): String

    /** `{"processes":[..],"filaments":[..],"defaultProcess":..,"defaultFilament":..}` or `{"error": ...}`. */
    @JvmStatic external fun nativeCompatiblePresets(vendor: String, printer: String): String

    /** `{"outline":[[x,y],..],"maxHeight":h}` or `{"error": ...}`. */
    @JvmStatic external fun nativePrinterBed(vendor: String, printer: String): String

    /** `{"handle":"<id>","objects":[..]}` or `{"error": ...}`. Release the handle with [nativeProjectRelease]. */
    @JvmStatic external fun nativeProjectLoad(path: String): String

    /** Several files on one plate; answers as [nativeProjectLoad]. */
    @JvmStatic external fun nativeProjectLoadAll(paths: Array<String>): String

    @JvmStatic external fun nativeProjectObjects(handle: Long): String

    @JvmStatic external fun nativeProjectEmpty(name: String): String

    @JvmStatic external fun nativeProjectAddFiles(handle: Long, paths: Array<String>, x: Double, y: Double): String

    @JvmStatic external fun nativeProjectAddShape(handle: Long, shape: Int, size: Double, x: Double, y: Double): String

    /**
     * A calibration test as a new project: `{"handle","objects","settings":{..},"name","notes":[..]}`
     * or `{"error"}`. [request] is the test's parameters; the settings are [presets] with [keys] = [values].
     */
    /** [wanted]'s values for [filament]: `{key: value}` or `{"error"}`. */
    @JvmStatic external fun nativeCalibrationValues(presets: String, keys: Array<String>, values: Array<String>, filament: Int, wanted: Array<String>): String

    /** A result `{key: value}` set for [filament]: `{"changes": {key: value}}` or `{"error"}`. */
    @JvmStatic external fun nativeCalibrationApply(presets: String, keys: Array<String>, values: Array<String>, filament: Int, result: String): String

    /** What the calibration forms need of the printer, or `{"error"}`. */
    @JvmStatic external fun nativeCalibrationPrinter(presets: String, keys: Array<String>, values: Array<String>, filament: Int): String

    @JvmStatic external fun nativeCalibrationCreate(request: String, presets: String, keys: Array<String>, values: Array<String>): String

    /** Undo history: [action] 0 records, 1 undoes, 2 redoes; `{"changed","canUndo","canRedo","objects"}` or `{"error"}`. */
    @JvmStatic external fun nativeProjectHistory(handle: Long, action: Int): String

    /** The filaments changed: [removed] (0-based, or -1) was taken away and [count] are left. */
    @JvmStatic external fun nativeProjectFilaments(handle: Long, removed: Int, count: Int)

    @JvmStatic external fun nativeProjectCenterOn(handle: Long, x: Double, y: Double)

    @JvmStatic external fun nativeProjectRelease(handle: Long)

    /** Saves the project as a desktop .3mf at [path] with the settings of [presetsJson] and [keys] = [values]: `{}` or `{"error"}`. */
    @JvmStatic external fun nativeProjectSave(handle: Long, path: String, presetsJson: String, keys: Array<String>, values: Array<String>): String

    /** The presets the project file was saved with, over [vendor]'s: `{"selection": {..} | null, "changes": {..}, "problems": [..]}` or `{"error"}`. */
    @JvmStatic external fun nativeProjectPresets(handle: Long, vendor: String): String

    /**
     * Reads an instance's transform, after the change in [editJson] when not empty
     * (see native/bridge/jni/ProjectJni.cpp): `{"transform":{..},"objects":[..]}` or `{"error": ...}`.
     */
    @JvmStatic external fun nativeInstanceTransform(handle: Long, objectIndex: Int, instanceIndex: Int, editJson: String): String

    // Object list (native/bridge/jni/ObjectJni.cpp): `{"object":{..},"objects":[..]}` or `{"error": ...}`.

    @JvmStatic external fun nativeObjectDetails(handle: Long, objectIndex: Int): String

    /** Applies one edit (EngineJson.encodeObjectEdit) and returns the object after it. */
    @JvmStatic external fun nativeObjectEdit(handle: Long, objectIndex: Int, editJson: String): String

    /**
     * Paints every face of an object's parts with [state] for a paint kind (0 supports,
     * 1 seam, 2 fuzzy skin, 3 colour) and keeps it; whether that changed what will be sliced.
     */
    @JvmStatic external fun nativePaintEverything(handle: Long, objectIndex: Int, kind: Int, state: Int): Boolean

    /** The setting keys an object (0), a part (1) or a height range (2) takes, as a JSON array. */
    @JvmStatic external fun nativeSettingKeys(scope: Int): String

    /** Splits an object into one object per piece: `{"placed": how many, "objects":[..]}` or `{"error": ...}`. */
    @JvmStatic external fun nativePlateSplit(handle: Long, objectIndex: Int): String

    /**
     * Reads or changes the plates: `actionJson` is EngineJson.encode(PlateAction).
     * Returns `{"current", "plates":[{"name","settings","instances"}], "objects":[..]}` or `{"error": ...}`.
     */
    @JvmStatic external fun nativePlates(handle: Long, actionJson: String): String

    /** Lines up instances (`refsJson`: [[object, instance], ..]) by an AlignMode; `{"placed","objects"}` or `{"error"}`. */
    @JvmStatic external fun nativePlateAlign(
        handle: Long, refsJson: String, mode: Int, toPlate: Boolean, presetsJson: String, keys: Array<String>, values: Array<String>,
    ): String

    /** The current plate's prime tower: `{"x","y","width","depth","height","brim","rotation","overlaps"}`, `{}` for none, or `{"error"}`. */
    @JvmStatic external fun nativePlateWipeTower(handle: Long, presetsJson: String, keys: Array<String>, values: Array<String>): String

    // Mesh tools (native/bridge/jni/MeshJni.cpp); requests are MeshToolsJson.encode.

    /** The cut's checks: `{"canCut","reason","problems",..}` or `{"error": ...}`. */
    @JvmStatic external fun nativeCutPreview(handle: Long, requestJson: String): String

    /** Cuts: `{"placed": how many pieces, "objects":[..]}` or `{"error": ...}`. */
    @JvmStatic external fun nativeCutPerform(handle: Long, requestJson: String): String

    /** What simplifying would leave (MeshToolsJson.encode(volume, settings)): `{"before","after"}` or `{"error"}`. */
    @JvmStatic external fun nativeSimplifyPreview(handle: Long, objectIndex: Int, requestJson: String): String

    /** Features under picks (MeshToolsJson.encode(MeasureRequest)) and what lies between: see MeshToolsJson.measureOutcome. */
    @JvmStatic external fun nativeMeasure(handle: Long, requestJson: String): String

    /** One assembly step (MeshToolsJson.encodeAssemble): `{"placed":0,"objects":[..]}` or `{"error"}`. */
    @JvmStatic external fun nativeAssemble(handle: Long, requestJson: String): String

    // Object tools (native/bridge/jni/ToolsJni.cpp); see ObjectToolsJson.

    /** Variable layer height: applies an action (ObjectToolsJson.encode) and returns the profile, or `{"error"}`. */
    @JvmStatic external fun nativeLayerProfile(
        handle: Long,
        objectIndex: Int,
        presetSelectionJson: String,
        overrideKeys: Array<String>,
        overrideValues: Array<String>,
        actionJson: String,
    ): String

    /** Brim ears: get, set or find (ObjectToolsJson.encodeEarsRequest); `{"ears":[[x,y,r]]}` or `{"error"}`. */
    @JvmStatic external fun nativeBrimEars(handle: Long, objectIndex: Int, instanceIndex: Int, requestJson: String): String

    /** An emboss source's size: `{"width","height"}` or `{"error"}`. */
    @JvmStatic external fun nativeEmbossSize(sourceJson: String): String

    /** Embosses onto a surface or as a new object: `{"placed","objects"}` or `{"error"}`. */
    /** An embossed volume's settings: `{"source","kind","surface","width","height"}`, `{}` for none, or `{"error"}`. */
    @JvmStatic external fun nativeEmbossed(handle: Long, objectIndex: Int, volume: Int): String

    /** Makes an embossed volume anew: `{"source","kind","surface"}`; returns `{"objects":[..]}` or `{"error"}`. */
    @JvmStatic external fun nativeEmbossUpdate(handle: Long, objectIndex: Int, volume: Int, requestJson: String): String

    /** Moves an embossed volume onto `{"pick":{..}}`; returns `{"objects":[..]}` or `{"error"}`. */
    @JvmStatic external fun nativeEmbossMove(handle: Long, volume: Int, requestJson: String): String

    /** Puts an object back on the bed after a text moved; returns `{"objects":[..]}` or `{"error"}`. */
    @JvmStatic external fun nativeEmbossSettle(handle: Long, objectIndex: Int): String

    @JvmStatic external fun nativeEmboss(handle: Long, requestJson: String): String

    /** Takes an instance off the plate. `{"objects":[..]}` after it, or `{"error": ...}`. */
    @JvmStatic external fun nativeProjectRemove(handle: Long, objectIndex: Int, instanceIndex: Int): String

    // Plate tools (native/bridge/jni/PlateJni.cpp). Each takes the slice's presets
    // and overrides, and returns `{"placed":n,"notPlaced":n,"objects":[..]}` or `{"error": ...}`.

    @JvmStatic external fun nativePlateArrange(
        handle: Long,
        presetSelectionJson: String,
        overrideKeys: Array<String>,
        overrideValues: Array<String>,
        optionsJson: String,
    ): String

    /** [objectIndex] -1: every instance. */
    @JvmStatic external fun nativePlateOrient(
        handle: Long,
        objectIndex: Int,
        instanceIndex: Int,
        presetSelectionJson: String,
        overrideKeys: Array<String>,
        overrideValues: Array<String>,
    ): String

    /** [count] -1: as many as fit (fill bed). */
    @JvmStatic external fun nativePlateAddCopies(
        handle: Long,
        objectIndex: Int,
        instanceIndex: Int,
        count: Int,
        presetSelectionJson: String,
        overrideKeys: Array<String>,
        overrideValues: Array<String>,
        optionsJson: String,
    ): String

    /**
     * Reads a G-code file for the preview (blocking, seconds for a large file):
     * `{"handle":"<id>","layerZs":[..],"printTimeSeconds":..,"moveCount":..,"filamentColors":[..]}`
     * or `{"error": ...}`. Release the handle with [nativePreviewRelease].
     */
    @JvmStatic external fun nativePreviewLoad(gcodePath: String): String

    @JvmStatic external fun nativePreviewRelease(handle: Long)

    /** `{"options":[...]}`: OrcaSlicer's definitions of [keys]. */
    @JvmStatic external fun nativeDescribeOptions(keys: Array<String>): String

    /** `{"process":[..],"filament":[..],"printer":[..]}`: the options each kind of preset holds. */
    @JvmStatic external fun nativePresetOptionKeys(): String

    /** `{"values":{...}}` of [keys] for a preset selection, or the engine defaults for an empty one. */
    @JvmStatic external fun nativeConfigValues(presetSelectionJson: String, keys: Array<String>): String

    /**
     * The desktop's rules between settings (OptionRules.hpp) for a preset selection
     * (or "" for the engine defaults) with [keys] = [values] over it, at [scope]
     * (RulesScope), showing filament slot [filament]. `{"error"}` on failure.
     */
    @JvmStatic external fun nativeReviewSettings(
        presetSelectionJson: String,
        keys: Array<String>,
        values: Array<String>,
        scope: Int,
        filament: Int,
    ): String

    /** The user's presets (see PresetCatalog::set_user_presets): `[{"kind","name","inherits","values"}]`. `{}` or `{"error"}`. */
    @JvmStatic external fun nativeSetUserPresets(presetsJson: String): String

    /** The user presets in the desktop preset file at [path], over [vendor]'s (PresetFiles.hpp): `{"presets": [..], "problems": [..]}` or `{"error"}`. */
    @JvmStatic external fun nativeReadPresetFile(vendor: String, path: String): String

    /** A user preset `{"kind","name","inherits","values"}` as the desktop saves one: `{"json": text}` or `{"error"}`. */
    @JvmStatic external fun nativeUserPresetJson(presetJson: String): String

    @JvmStatic external fun nativeCreateCancelToken(): Long

    @JvmStatic external fun nativeRequestCancel(token: Long)

    @JvmStatic external fun nativeReleaseCancelToken(token: Long)

    /** [presetSelectionJson] is `{"vendor","printer","process","filaments":[..]}`, or empty for engine defaults. */
    @JvmStatic external fun nativeSlice(
        modelPath: String,
        outputPath: String,
        presetSelectionJson: String,
        overrideKeys: Array<String>,
        overrideValues: Array<String>,
        listener: NativeProgressListener,
        cancelToken: Long,
    ): String

    /** The object's texture layer stack, after `requestJson`'s action (TextureJni.cpp); `{"error"}` on failure. */
    @JvmStatic external fun nativeTextureStack(projectHandle: Long, objectIndex: Int, requestJson: String): String

    /** Bakes the object's painted texture layers; `{"canceled":true}` when [cancelToken] stopped it. */
    @JvmStatic external fun nativeTextureBake(projectHandle: Long, objectIndex: Int, listener: NativeProgressListener, cancelToken: Long): String

    /** `{"textures":[{"name","path"}]}`: the textures shipped with the app. */
    @JvmStatic external fun nativeTextureLibrary(): String

    /**
     * The relief a bake of the object would make, not kept (blocking). A preview
     * handle for NativeViewport.nativeTexturePreviewShow and [nativeTexturePreviewFree],
     * or 0 when [cancelToken] stopped it.
     */
    @JvmStatic external fun nativeTexturePreviewCompute(projectHandle: Long, objectIndex: Int, cancelToken: Long): Long

    @JvmStatic external fun nativeTexturePreviewTriangles(previewHandle: Long): Long

    @JvmStatic external fun nativeTexturePreviewFree(previewHandle: Long)

    /** Like [nativeSlice], for a loaded project sliced as placed. */
    @JvmStatic external fun nativeSliceProject(
        projectHandle: Long,
        outputPath: String,
        presetSelectionJson: String,
        overrideKeys: Array<String>,
        overrideValues: Array<String>,
        listener: NativeProgressListener,
        cancelToken: Long,
    ): String
}

/** Receives slicing progress on the slicing thread. */
fun interface NativeProgressListener {
    fun onProgress(percent: Int, message: String)
}
