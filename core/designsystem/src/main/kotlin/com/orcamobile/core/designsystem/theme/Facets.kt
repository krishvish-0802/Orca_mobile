package com.orcamobile.core.designsystem.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.min

/*
 * The app's shapes are cut, not rounded: phones are slabs with corners, so is
 * everything on them. Where other apps use a pill or a circle, Orca uses an
 * octagon; cards, sheets and panels have their corners chamfered. Every cut's
 * two edges are eased a touch, as polished glass is, so the facets catch the
 * light instead of ending sharp.
 */

/**
 * A chamfered shape whose corners are cut by [topStart] … [bottomStart] and
 * whose every vertex (where a cut meets a side) is eased over [softness] of
 * the cut. A corner of zero stays square. A [CornerBasedShape], so Material
 * copies it per corner (segmented buttons) and the glass lens reads its cuts.
 */
class SoftCutCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    private val softness: Float = DEFAULT_SOFTNESS,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val ltr = layoutDirection == LayoutDirection.Ltr
        val topLeft = if (ltr) topStart else topEnd
        val topRight = if (ltr) topEnd else topStart
        val bottomRight = if (ltr) bottomEnd else bottomStart
        val bottomLeft = if (ltr) bottomStart else bottomEnd
        val w = size.width
        val h = size.height
        // The outline's vertices, clockwise from the top left, each with how far it's eased.
        val vertices = ArrayList<Pair<Offset, Float>>(8)
        fun corner(cut: Float, before: Offset, at: Offset, after: Offset) {
            if (cut <= 0f) {
                vertices += at to 0f
            } else {
                vertices += before to cut * softness
                vertices += after to cut * softness
            }
        }
        corner(topLeft, Offset(0f, topLeft), Offset.Zero, Offset(topLeft, 0f))
        corner(topRight, Offset(w - topRight, 0f), Offset(w, 0f), Offset(w, topRight))
        corner(bottomRight, Offset(w, h - bottomRight), Offset(w, h), Offset(w - bottomRight, h))
        corner(bottomLeft, Offset(bottomLeft, h), Offset(0f, h), Offset(0f, h - bottomLeft))
        return Outline.Generic(roundedPolygon(vertices))
    }

    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize): CornerBasedShape =
        SoftCutCornerShape(topStart, topEnd, bottomEnd, bottomStart, softness)

    override fun equals(other: Any?): Boolean =
        other is SoftCutCornerShape && topStart == other.topStart && topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd && bottomStart == other.bottomStart && softness == other.softness

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return 31 * result + softness.hashCode()
    }

    override fun toString(): String = "SoftCutCornerShape(topStart = $topStart, topEnd = $topEnd, bottomEnd = $bottomEnd, bottomStart = $bottomStart)"
}

/** A closed path through [vertices], each eased over its distance along both its edges (at most half of either). */
private fun roundedPolygon(vertices: List<Pair<Offset, Float>>): Path = Path().apply {
    val count = vertices.size
    for (i in 0 until count) {
        val (at, ease) = vertices[i]
        val previous = vertices[(i + count - 1) % count].first
        val next = vertices[(i + 1) % count].first
        val toPrevious = previous - at
        val toNext = next - at
        val lengthPrevious = hypot(toPrevious.x, toPrevious.y)
        val lengthNext = hypot(toNext.x, toNext.y)
        val d = min(ease, min(lengthPrevious, lengthNext) / 2f)
        if (d <= 0f || lengthPrevious == 0f || lengthNext == 0f) {
            if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
            continue
        }
        val start = at + toPrevious * (d / lengthPrevious)
        val end = at + toNext * (d / lengthNext)
        if (i == 0) moveTo(start.x, start.y) else lineTo(start.x, start.y)
        quadraticTo(at.x, at.y, end.x, end.y)
    }
    close()
}

/** A chamfered shape cutting every corner by [size]. */
fun SoftCutCornerShape(size: Dp): SoftCutCornerShape = SoftCutCornerShape(CornerSize(size), CornerSize(size), CornerSize(size), CornerSize(size))

/** A chamfered shape cutting each corner by its own amount. */
fun SoftCutCornerShape(topStart: Dp = 0.dp, topEnd: Dp = 0.dp, bottomEnd: Dp = 0.dp, bottomStart: Dp = 0.dp): SoftCutCornerShape =
    SoftCutCornerShape(CornerSize(topStart), CornerSize(topEnd), CornerSize(bottomEnd), CornerSize(bottomStart))

/** A chamfered shape cutting every corner by [percent] of its shorter side. */
fun SoftCutCornerShape(percent: Int): SoftCutCornerShape =
    SoftCutCornerShape(CornerSize(percent), CornerSize(percent), CornerSize(percent), CornerSize(percent))

/**
 * The octagon: corners cut by 29% of the shorter side, so a square becomes a
 * regular octagon and a wide button a long, symmetric eight-sided bar.
 */
val OctagonShape: CornerBasedShape = SoftCutCornerShape(percent = OCTAGON_CUT_PERCENT)

/** Chamfers for slabs, small to large: fields, chips, tiles, cards and panels, sheets. */
object Facets {
    val ExtraSmall = SoftCutCornerShape(4.dp)
    val Small = SoftCutCornerShape(7.dp)
    val Medium = SoftCutCornerShape(10.dp)
    val Large = SoftCutCornerShape(14.dp)
    val ExtraLarge = SoftCutCornerShape(18.dp)
}

/** A regular octagon's corner cut over its side: 1 / (2 + √2). */
private const val OCTAGON_CUT_PERCENT = 29

/** How much of each cut is eased at either end: a touch, the facets stay crisp. */
private const val DEFAULT_SOFTNESS = 0.3f
