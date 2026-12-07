package com.orcamobile.core.designsystem.glass

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Frost that comes on gradually, with no line where it starts: over [still]
 * (a picture of what's behind, for a view Compose can't blur itself, a GL
 * plate), clear up to [clearUntil] px from this box's top (or left, [across])
 * and fully frosted [feather] further on: the picture blurred and tinted, the
 * blur and the tint both rising across the feather. [reverse]: the other way
 * round, frosted at the top (or left), clear from [clearUntil] on.
 */
@Composable
fun ProgressiveFrost(
    still: ImageBitmap?,
    clearUntil: Float,
    modifier: Modifier = Modifier,
    feather: Dp = 120.dp,
    across: Boolean = false,
    reverse: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    // Mostly the surface: an even pane whatever lies behind (a dark plate, a light sky), the plate
    // only showing through as a soft glow.
    val tint = colors.surface.copy(alpha = if (colors.isDark) 0.72f else 0.8f)
    Box(
        modifier
            // Drawn apart, so the mask below takes it away by degrees.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val length = if (across) size.width else size.height
                if (length <= 0f) return@drawWithContent
                val stops = if (reverse) {
                    val end = (clearUntil / length).coerceIn(0f, 1f)
                    val start = ((clearUntil - feather.toPx()) / length).coerceIn(0f, end)
                    arrayOf(0f to Color.Black, start to Color.Black, end to Color.Transparent, 1f to Color.Transparent)
                } else {
                    val start = (clearUntil / length).coerceIn(0f, 1f)
                    val end = ((clearUntil + feather.toPx()) / length).coerceIn(start, 1f)
                    arrayOf(0f to Color.Transparent, start to Color.Transparent, end to Color.Black, 1f to Color.Black)
                }
                val mask = if (across) Brush.horizontalGradient(*stops) else Brush.verticalGradient(*stops)
                drawRect(mask, blendMode = BlendMode.DstIn)
            },
    ) {
        if (still != null) {
            Image(
                still,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(28.dp, BlurredEdgeTreatment.Rectangle) else Modifier),
            )
        }
        Box(Modifier.fillMaxSize().background(tint))
    }
}

/**
 * Lays this out past its parent's edges by the given amounts (drawing there
 * too): a plate reaching under a top bar or a dock, so nothing cuts it off.
 */
fun Modifier.bleed(top: Dp = 0.dp, bottom: Dp = 0.dp, end: Dp = 0.dp, start: Dp = 0.dp): Modifier = layout { measurable, constraints ->
    val up = top.roundToPx()
    val down = bottom.roundToPx()
    val right = end.roundToPx()
    val left = start.roundToPx()
    val width = constraints.maxWidth + left + right
    val height = constraints.maxHeight + up + down
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = height, maxHeight = height))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-left, -up) }
}
