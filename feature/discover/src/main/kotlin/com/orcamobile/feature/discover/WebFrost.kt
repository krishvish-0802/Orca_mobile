package com.orcamobile.feature.discover

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.glass.isDark
import com.orcamobile.core.designsystem.theme.OrcaMotion
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Frosted glass behind bars floating over a web page: the page, blurred and
 * tinted, inside [bands] (in this box's own pixels). A web view can't be
 * blurred live (drawing it into a second picture makes it flicker), so while
 * [active] it's pictured a few times a second, small, and the picture blurred:
 * close enough to live as the page scrolls under the bars. Lay it out over the
 * page, the same size.
 */
@Composable
internal fun WebFrost(
    page: () -> View?,
    active: Boolean,
    bands: List<Rect>,
    modifier: Modifier = Modifier,
) {
    val shown by animateFloatAsState(if (active) 1f else 0f, OrcaMotion.smooth(), label = "frost")
    val currentPage by rememberUpdatedState(page)
    var target by remember { mutableStateOf<Bitmap?>(null) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var frame by remember { mutableIntStateOf(0) }
    // Where the blur is drawn (Android 12+) a fifth of the size is plenty; before, smaller still, soft when stretched.
    val scale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.2f else 0.06f
    LaunchedEffect(active) {
        while (active) {
            val view = currentPage()
            if (view != null && view.width > 0 && view.height > 0) {
                val width = (view.width * scale).roundToInt().coerceAtLeast(1)
                val height = (view.height * scale).roundToInt().coerceAtLeast(1)
                val bitmap = target?.takeIf { it.width == width && it.height == height }
                    ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                        target = it
                        image = it.asImageBitmap()
                    }
                view.drawScaled(bitmap, scale)
                frame++
            }
            delay(REFRESH_MILLIS)
        }
    }
    val colors = MaterialTheme.colorScheme
    val tint = colors.surface.copy(alpha = if (colors.isDark) 0.5f else 0.55f)
    val rim = Color.White.copy(alpha = if (colors.isDark) 0.14f else 0.5f)
    if (shown <= 0f || bands.isEmpty()) return
    Box(
        modifier
            .graphicsLayer { alpha = shown }
            .drawWithContent {
                val path = Path().apply { bands.forEach { addRect(it) } }
                val content = this
                clipPath(path) {
                    content.drawContent()
                    drawRect(tint)
                }
                // A hairline where each band meets the page.
                for (band in bands) {
                    val y = if (band.top <= 0f) band.bottom else band.top
                    drawLine(rim, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
            },
    ) {
        androidx.compose.foundation.Canvas(
            Modifier
                .fillMaxSize()
                .blur(24.dp, BlurredEdgeTreatment.Rectangle),
        ) {
            frame // Redrawn with each new picture.
            image?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low) }
        }
    }
}

/** Draws what the view shows now into [target], [scale] times its size. */
private fun View.drawScaled(target: Bitmap, scale: Float) {
    target.eraseColor(android.graphics.Color.WHITE)
    val canvas = Canvas(target)
    canvas.scale(scale, scale)
    canvas.translate(-scrollX.toFloat(), -scrollY.toFloat())
    draw(canvas)
}

/** How often the page is pictured while the frost shows. */
private const val REFRESH_MILLIS = 150L
