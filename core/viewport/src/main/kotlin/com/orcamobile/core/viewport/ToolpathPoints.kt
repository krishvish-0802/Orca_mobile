package com.orcamobile.core.viewport

import com.orcamobile.core.model.ToolpathFeature
import com.orcamobile.core.model.ToolpathPoint

/** Values per point in the viewport's arrays (toolpath_point_array in ViewportJni.cpp). */
internal const val TOOLPATH_POINT_VALUES = 17

/** A point as the native viewport reports it, in toolpath_point_array's order; null if it's short. */
internal fun toolpathPoint(values: FloatArray): ToolpathPoint? {
    if (values.size < TOOLPATH_POINT_VALUES) return null
    return ToolpathPoint(
        x = values[0],
        y = values[1],
        z = values[2],
        feature = ToolpathFeature.fromIndex(values[3].toInt()),
        travel = values[4] != 0f,
        speed = values[5],
        actualSpeed = values[6],
        flow = values[7],
        width = values[8],
        height = values[9],
        fanPercent = values[10],
        temperature = values[11],
        layer = values[12].toInt(),
        layerZ = values[13],
        layerTimeSeconds = values[14],
        elapsedSeconds = values[15],
        extruder = values[16].toInt(),
    )
}
