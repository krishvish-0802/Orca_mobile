package com.orcamobile.core.designsystem.glass

import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/**
 * What glass laid over it frosts: content marked with [glassSource]. (Views of
 * their own, a GL surface or a web page, aren't seen through; glass over them
 * is tinted instead.)
 */
@Stable
class GlassSource internal constructor(internal val haze: HazeState)

@Composable
fun rememberGlassSource(): GlassSource {
    return remember { GlassSource(HazeState()) }
}

/** Marks this content as what glass over it (from [source]) shows, frosted. */
fun Modifier.glassSource(source: GlassSource): Modifier = hazeSource(source.haze)

/** The backdrop glass frosts by default: the app's [GlassBackdrop]. */
val LocalGlassBackdrop = staticCompositionLocalOf<GlassSource?> { null }

/** Whether the colours are the dark ones. */
val ColorScheme.isDark: Boolean get() = background.luminance() < 0.5f

/**
 * A page's backdrop: soft colour (from the theme: the wallpaper's colours on
 * Android 12+) for the glass above to frost. [content] goes on top of it, and
 * its glass sees it. [seed] arranges the colour, so pages differ a little.
 * It's opaque: pages sliding over each other hide what they cover.
 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier, seed: Int = 0, content: @Composable () -> Unit) {
    val source = rememberGlassSource()
    Box(modifier) {
        AmbientBackground(Modifier.matchParentSize().glassSource(source), seed)
        CompositionLocalProvider(LocalGlassBackdrop provides source) { content() }
    }
}

/**
 * Three large faceted crystals of the theme's colours over its background:
 * octagons, each turned its own way, glowing from the middle out to a faint
 * cut edge, so the glass above frosts something angular, as the app is.
 * Still, not animated: a backdrop that never stops moving would keep the
 * screen redrawing (and the battery draining) while nothing happens.
 */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier, seed: Int = 0) {
    val colors = MaterialTheme.colorScheme
    val strength = if (colors.isDark) 0.34f else 0.5f
    val crystals = listOf(colors.primaryContainer, colors.tertiaryContainer, colors.secondaryContainer)
    val turn = (seed % 360) * (PI / 180).toFloat()
    Canvas(modifier) {
        drawRect(colors.background)
        val anchors = listOf(Offset(0.15f, 0.12f), Offset(0.9f, 0.45f), Offset(0.25f, 0.9f))
        crystals.forEachIndexed { index, colour ->
            val angle = turn + index * 2.1f
            val centre = Offset(
                size.width * (anchors[index].x + 0.1f * cos(angle)),
                size.height * (anchors[index].y + 0.06f * sin(angle * 1.3f)),
            )
            val radius = size.maxDimension * (0.5f + 0.05f * sin(angle))
            drawPath(
                octagon(centre, radius, spin = angle * 0.4f),
                Brush.radialGradient(
                    listOf(colour.copy(alpha = strength), colour.copy(alpha = strength * 0.45f), colour.copy(alpha = strength * 0.12f)),
                    center = centre,
                    radius = radius,
                ),
            )
        }
    }
}

/** A regular octagon around [centre], [radius] to its corners, turned by [spin] radians. */
private fun octagon(centre: Offset, radius: Float, spin: Float): Path = Path().apply {
    for (corner in 0 until 8) {
        val at = spin + corner * (PI / 4).toFloat() + (PI / 8).toFloat()
        val point = Offset(centre.x + radius * cos(at), centre.y + radius * sin(at))
        if (corner == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
    }
    close()
}

/**
 * Frosted glass of [shape]: what's behind ([source], the app's backdrop by
 * default) blurred and tinted ([tint], the surface colour by default), a
 * sheen across its top and a hairline rim catching the light. A live blur
 * redraws with everything under it, every frame, so only what floats over
 * moving content asks for it ([blur]: the bars, the edge panel); the rest is
 * tint only, which looks the same over the still backdrop and costs nothing.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.glass(
    shape: Shape,
    tint: Color = Color.Unspecified,
    blur: Boolean = false,
    source: GlassSource? = LocalGlassBackdrop.current,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    val fill = if (tint.isSpecified) tint else colors.surface.copy(alpha = if (dark) 0.46f else 0.58f)
    val sheen = Color.White.copy(alpha = if (dark) 0.06f else 0.22f)
    val rim = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.24f else 0.7f),
            Color.White.copy(alpha = if (dark) 0.04f else 0.12f),
            Color.White.copy(alpha = if (dark) 0.14f else 0.38f),
        ),
    )
    val backdrop = source?.takeIf { blur }
    return this
        .clip(shape)
        .then(
            if (backdrop != null) {
                Modifier.hazeEffect(backdrop.haze) {
                    // Blurred from a third of the resolution: a blur hides the difference, and it's
                    // a ninth of the pixels to draw each frame.
                    inputScale = HazeInputScale.Auto
                    backgroundColor = colors.background
                    tints = listOf(HazeTint(fill))
                    blurRadius = 26.dp
                    noiseFactor = 0.05f
                    fallbackTint = HazeTint(fill.copy(alpha = (fill.alpha + 0.3f).coerceAtMost(0.95f)))
                }
            } else {
                Modifier.background(fill)
            },
        )
        .drawBehind {
            drawRect(Brush.verticalGradient(0f to sheen, 0.5f to Color.Transparent))
        }
        .border(1.dp, rim, shape)
}

/**
 * Sinks a little while pressed and springs back with a bounce when let go;
 * with [feel], a click under the finger as it goes down and a lighter one as
 * it comes up, like a real button.
 */
@Composable
fun Modifier.pressBounce(interaction: InteractionSource, pressedScale: Float = OrcaMotion.PRESSED_SCALE, feel: Boolean = true): Modifier {
    val haptics = rememberHaptics()
    if (feel) {
        LaunchedEffect(interaction) {
            interaction.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> haptics.press()
                    is PressInteraction.Release -> haptics.release()
                }
            }
        }
    }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, OrcaMotion.bouncy(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * A piece of glass ([glass]) holding [content]; with [onClick] it presses in
 * with a bounce and brightens under the finger.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    blur: Boolean = false,
    source: GlassSource? = LocalGlassBackdrop.current,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val glow by animateFloatAsState(if (pressed) 1f else 0f, OrcaMotion.snappy(), label = "glow")
    val glowColour = if (MaterialTheme.colorScheme.isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.3f)
    Box(
        modifier
            .then(if (onClick != null && enabled) Modifier.pressBounce(interaction) else Modifier)
            .glass(shape, tint, blur, source)
            .drawWithContent {
                drawContent()
                if (glow > 0f) drawRect(glowColour.copy(alpha = glowColour.alpha * glow))
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = contentAlignment,
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { content() }
    }
}

/** A round glass button holding an icon. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 44.dp,
    tint: Color = Color.Unspecified,
    source: GlassSource? = LocalGlassBackdrop.current,
) {
    GlassSurface(
        modifier = modifier.size(size),
        shape = OctagonShape,
        onClick = onClick,
        enabled = enabled,
        tint = tint,
        source = source,
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.size(size * 0.5f),
        )
    }
}
