package com.orcamobile.core.designsystem.component

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.glass.isDark
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.core.designsystem.theme.SoftCutCornerShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A panel that slides in over [content] from the left edge, leaving a strip on
 * the right through which [content] shows, blurred and dimmed; tapping or
 * dragging that strip puts the panel away. It opens from a grip on the left
 * edge (tap it, or swipe it right; the grip is kept from the system's back
 * gesture) or by setting [open]. [content] is told when the panel covers it,
 * so a view Compose can't blur (a GL surface) can show a still instead.
 */
@Composable
fun EdgePanel(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    gripDescription: String,
    modifier: Modifier = Modifier,
    panel: @Composable () -> Unit,
    content: @Composable (covered: Boolean) -> Unit,
) {
    val progress = remember { Animatable(if (open) 1f else 0f) }
    val currentOpen by rememberUpdatedState(open)
    val setOpen by rememberUpdatedState(onOpenChange)
    val scope = rememberCoroutineScope()
    // Opens with a bounce (it overshoots and the panel stretches a touch), closes smoothly.
    val haptics = rememberHaptics()
    var settled by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        // A thud as it opens or folds away (not when first shown).
        if (open != settled) haptics.snap()
        settled = open
        progress.animateTo(if (open) 1f else 0f, if (open) OrcaMotion.bouncy() else OrcaMotion.smooth())
    }
    BackHandler(enabled = open) { onOpenChange(false) }
    // The panel is composed a moment after the screen shows and kept (hidden) while shut, so
    // opening it is only the slide: a panel as big as the print settings, composed on the
    // first frame of opening, stalled that frame.
    var warm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(WARM_UP_MILLIS)
        warm = true
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val panelWidth = min(maxWidth - 64.dp, 520.dp)
        val widthPx = with(LocalDensity.current) { panelWidth.toPx() }
        val shown = progress.value
        // A drag follows the finger, then settles open or shut by where it was let go.
        val drag = Modifier.pointerInput(widthPx) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    val settleOpen = progress.value > 0.4f
                    setOpen(settleOpen)
                    scope.launch { progress.animateTo(if (settleOpen) 1f else 0f, OrcaMotion.bouncy()) }
                },
                onDragCancel = { scope.launch { progress.animateTo(if (currentOpen) 1f else 0f, OrcaMotion.bouncy()) } },
            ) { change, amount ->
                change.consume()
                // Past fully open it gives like rubber: harder the further it's pulled.
                val now = progress.value
                // A knock as it's pulled past open, into the rubber.
                if (now < 1f && now + amount / widthPx >= 1f) haptics.limit()
                val resistance = if (now >= 1f && amount > 0f) 0.25f / (1f + (now - 1f) * 20f) else 1f
                scope.launch { progress.snapTo((now + amount / widthPx * resistance).coerceIn(0f, MAX_STRETCH)) }
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                // Blurred while the panel is out, at one radius throughout: a blur that doesn't
                // change is drawn once and kept (one whose radius followed the slide was redrawn
                // every frame of it, and dropped the slide to 30 fps).
                .then(if (shown > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(BEHIND_BLUR, BlurredEdgeTreatment.Rectangle) else Modifier),
        ) {
            content(shown > 0f)
        }

        if (!open) {
            // The grip on the left edge: tap or swipe it open. It stays while a
            // swipe pulls the panel out over it, so the swipe isn't lost.
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(24.dp)
                    .height(200.dp)
                    .systemGestureExclusion()
                    .semantics { contentDescription = gripDescription }
                    .clickable { onOpenChange(true) }
                    .then(drag),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 4.dp)
                        .size(width = 5.dp, height = 56.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), SoftCutCornerShape(2.dp)),
                )
            }
        }
        if (shown > 0f) {
            // What's behind, dimmed: a tap or a drag puts the panel away.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.3f * shown.coerceAtMost(1f)))
                    .pointerInput(Unit) { detectTapGestures { setOpen(false) } }
                    .then(drag),
            )
        }
        if (shown > 0f || warm) {
            val dark = MaterialTheme.colorScheme.isDark
            Box(
                Modifier
                    .width(panelWidth)
                    .fillMaxHeight()
                    // Shut: laid out (its content kept) but not placed, so nothing of it draws.
                    .then(if (shown > 0f) Modifier else Modifier.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {}
                    })
                    .offset { IntOffset(((shown.coerceAtMost(1f) - 1f) * widthPx).roundToInt(), 0) }
                    // Beyond open (a bounce, a pull) it stretches from the left edge.
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = progress.value.coerceAtLeast(1f)
                    }
                    // A pane that slides: tinted, not sampling what's behind (which would be
                    // redrawn, blurred and bent, for every frame of the slide).
                    .glass(
                        SoftCutCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                        tint = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.84f else 0.88f),
                        source = null,
                    ),
            ) {
                panel()
            }
        }
    }
}

/** How much what's behind the open panel is blurred. */
private val BEHIND_BLUR = 20.dp

/** How long after the screen shows its panel is composed, hidden. */
private const val WARM_UP_MILLIS = 700L

/** How far past open the panel stretches at most. */
private const val MAX_STRETCH = 1.06f
