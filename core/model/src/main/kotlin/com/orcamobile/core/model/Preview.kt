package com.orcamobile.core.model

/** Identifies a G-code file read into the engine for previewing. */
@JvmInline
value class PreviewId(val value: String)

/** What the preview shows about a G-code file. */
data class GCodePreviewSummary(
    val id: PreviewId,
    val gcodePath: String,
    /** Top of each layer, mm. */
    val layerZs: List<Float>,
    val printTimeSeconds: Double,
    val moveCount: Long,
    /** "#RRGGBB" per extruder. */
    val filamentColors: List<String>,
) {
    val layerCount: Int get() = layerZs.size
}

/**
 * What colors the toolpaths, as in OrcaSlicer's preview legend. [nativeValue]
 * is shared with the viewport (ToolpathColoring in native/viewport).
 */
enum class ToolpathColoring(val nativeValue: Int) {
    FeatureType(0),
    Height(1),
    Width(2),
    Speed(3),
    FanSpeed(4),
    Temperature(5),
    VolumetricFlowRate(6),
    LayerTime(7),
    Filament(8),
}

/**
 * What a stretch of toolpath prints, as the desktop's preview names it. The order
 * is libvgcode's EGCodeExtrusionRole, which the viewport reports by index.
 */
enum class ToolpathFeature {
    None,
    InnerWall,
    OuterWall,
    OverhangWall,
    SparseInfill,
    InternalSolidInfill,
    TopSurface,
    Ironing,
    Bridge,
    GapFill,
    Skirt,
    Support,
    SupportInterface,
    PrimeTower,
    Custom,
    BottomSurface,
    InternalBridge,
    Brim,
    SupportTransition,
    Mixed,
    ;

    companion object {
        fun fromIndex(index: Int): ToolpathFeature = entries.getOrElse(index) { None }
    }
}

/** A point of the sliced toolpaths and the move that ends there: what the preview tells about it. */
data class ToolpathPoint(
    /** Where it is on the plate, mm. */
    val x: Float,
    val y: Float,
    val z: Float,
    val feature: ToolpathFeature,
    /** A move without extruding. */
    val travel: Boolean,
    /** mm/s as the G-code sets it, and as reached after acceleration. */
    val speed: Float,
    val actualSpeed: Float,
    /** mm³/s. */
    val flow: Float,
    /** Line width and layer height, mm. */
    val width: Float,
    val height: Float,
    val fanPercent: Float,
    val temperature: Float,
    /** 0-based. */
    val layer: Int,
    val layerZ: Float,
    val layerTimeSeconds: Float,
    /** How far into the print, s. */
    val elapsedSeconds: Float,
    /** 0-based. */
    val extruder: Int,
)
