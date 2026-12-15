package com.orcamobile.core.designsystem.glass

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Frost that comes on gradually, with no line where it starts: over [still]
 * (a small picture of what's behind, for a view Compose can't blur itself, a
 * GL plate), clear up to [clearUntil] px from this box's top (or left,
 * [across]) and fully frosted [feather] further on: the picture softened and
 * tinted, rising across the feather. [reverse]: the other way round, frosted
 * at the top (or left), clear from [clearUntil] on.
 *
 * The picture is softened once, off the main thread, and stretched to fill
 * (a small blurred picture, smoothly scaled up, reads as a big blur): no
 * live blur to redraw as the frost's edge moves with a dock or a pull.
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
    var softened by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(still) {
        softened = still?.let { withContext(Dispatchers.Default) { soften(it) } }
    }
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
        softened?.let { picture ->
            Image(
                picture,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(Modifier.fillMaxSize().background(tint))
    }
}

/**
 * [picture] softened: three passes of a box blur each way (close to a
 * gaussian), over a radius a twentieth of its width; on a small picture
 * (a tenth of the screen), a few milliseconds.
 */
private fun soften(picture: ImageBitmap): ImageBitmap {
    val bitmap = picture.asAndroidBitmap().let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val radius = (w / 20).coerceIn(1, 24)
    val scratch = IntArray(pixels.size)
    repeat(3) {
        boxBlur(pixels, scratch, w, h, radius, horizontal = true)
        boxBlur(scratch, pixels, w, h, radius, horizontal = false)
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** One box-blur pass of [from] into [to], along rows ([horizontal]) or columns, edges clamped. */
private fun boxBlur(from: IntArray, to: IntArray, w: Int, h: Int, radius: Int, horizontal: Boolean) {
    val lines = if (horizontal) h else w
    val length = if (horizontal) w else h
    val span = radius * 2 + 1
    for (line in 0 until lines) {
        fun at(i: Int): Int {
            val c = i.coerceIn(0, length - 1)
            return if (horizontal) line * w + c else c * w + line
        }
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        for (i in -radius..radius) {
            val p = from[at(i)]
            a += p ushr 24
            r += (p shr 16) and 0xFF
            g += (p shr 8) and 0xFF
            b += p and 0xFF
        }
        for (i in 0 until length) {
            to[at(i)] = ((a / span) shl 24) or ((r / span) shl 16) or ((g / span) shl 8) or (b / span)
            val out = from[at(i - radius)]
            val into = from[at(i + radius + 1)]
            a += (into ushr 24) - (out ushr 24)
            r += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
            g += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
            b += (into and 0xFF) - (out and 0xFF)
        }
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
