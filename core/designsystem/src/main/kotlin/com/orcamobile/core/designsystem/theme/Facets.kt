package com.orcamobile.core.designsystem.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.unit.dp

/**
 * The app's shapes are cut, not rounded: phones are slabs with corners, so is
 * everything on them. Where other apps use a pill or a circle, Orca uses an
 * octagon; cards, sheets and panels have their corners chamfered.
 */

/**
 * The octagon: corners cut by 29% of the shorter side, so a square becomes a
 * regular octagon and a wide button a long, symmetric eight-sided bar.
 */
val OctagonShape: CornerBasedShape = CutCornerShape(percent = OCTAGON_CUT_PERCENT)

/** Chamfers for slabs, small to large: fields, chips, tiles, cards and panels, sheets. */
object Facets {
    val ExtraSmall = CutCornerShape(4.dp)
    val Small = CutCornerShape(7.dp)
    val Medium = CutCornerShape(10.dp)
    val Large = CutCornerShape(14.dp)
    val ExtraLarge = CutCornerShape(18.dp)
}

/** A regular octagon's corner cut over its side: 1 / (2 + √2). */
private const val OCTAGON_CUT_PERCENT = 29
