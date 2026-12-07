package com.orcamobile.core.designsystem.layout

import androidx.compose.ui.unit.Dp

/**
 * How a screen with the build plate on it is shared, the same everywhere:
 * upright, the plate has the upper half (at least) and menus the lower;
 * on its side, the plate has the right [WIDE] of the width and menus the
 * left. The two meet in frost that comes on gradually, never a line.
 */
object PlateSplit {
    /** Upright: the plate's share of the screen's height, at the top. */
    const val UPRIGHT = 0.5f

    /** On its side: the plate's share of the screen's width, at the right. */
    const val WIDE = 0.6f

    /** Whether a screen this size is laid out on its side. */
    fun wide(width: Dp, height: Dp): Boolean = width > height
}
