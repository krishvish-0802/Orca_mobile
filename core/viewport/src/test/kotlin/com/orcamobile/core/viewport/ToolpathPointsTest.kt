package com.orcamobile.core.viewport

import com.orcamobile.core.model.ToolpathFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolpathPointsTest {

    @Test
    fun readsThePointInTheNativeOrder() {
        val point = toolpathPoint(
            floatArrayOf(10f, 20f, 0.4f, 2f, 0f, 200f, 180f, 12.5f, 0.42f, 0.2f, 100f, 220f, 1f, 0.4f, 31f, 95f, 0f),
        )!!
        assertEquals(10f, point.x)
        assertEquals(ToolpathFeature.OuterWall, point.feature)
        assertEquals(200f, point.speed)
        assertEquals(180f, point.actualSpeed)
        assertEquals(12.5f, point.flow)
        assertEquals(1, point.layer)
        assertEquals(95f, point.elapsedSeconds)
    }

    @Test
    fun anUnknownRoleIsNone() {
        val values = FloatArray(TOOLPATH_POINT_VALUES).also { it[3] = 99f; it[4] = 1f }
        val point = toolpathPoint(values)!!
        assertEquals(ToolpathFeature.None, point.feature)
        assertTrue(point.travel)
    }

    @Test
    fun aShortArrayIsNoPoint() {
        assertNull(toolpathPoint(FloatArray(0)))
        assertNull(toolpathPoint(FloatArray(TOOLPATH_POINT_VALUES - 1)))
    }
}
