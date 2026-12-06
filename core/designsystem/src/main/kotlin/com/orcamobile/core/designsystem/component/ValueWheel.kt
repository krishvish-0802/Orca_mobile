package com.orcamobile.core.designsystem.component

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OrcaMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A thumbwheel, as on an old radio or a fine car's climate control: a drum of
 * ticks turned sideways with a finger (it spins on when flicked and settles on
 * a whole [step] with a click), the value it's at written large over its
 * middle. [base]: the value before any turning (it's taken up anew when it
 * changes while the wheel rests); [onChange] gets each turn as the value it
 * went from and to; [onSettled] follows each turn once the wheel stops.
 */
@Composable
fun ValueWheel(
    base: Double,
    onChange: (from: Double, to: Double) -> Unit,
    onSettled: () -> Unit,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    /** A second reading beside the value, smaller (what a percentage comes to in mm, say), or none. */
    detail: (Double) -> String? = { null },
    accent: Color = MaterialTheme.colorScheme.primary,
    step: Double = 1.0,
    majorEvery: Int = 5,
    labelEvery: Int = 15,
    range: ClosedFloatingPointRange<Double> = -1e9..1e9,
) {
    // How far it's been turned since [base], in value units, and how much of that was handed on.
    var turned by remember { mutableFloatStateOf(0f) }
    var handed by remember { mutableFloatStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    val currentBase by rememberUpdatedState(base)
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnSettled by rememberUpdatedState(onSettled)
    LaunchedEffect(base) {
        if (!busy) {
            turned = 0f
            handed = 0f
        }
    }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val tickPx = with(LocalDensity.current) { TICK_SPACING.toPx() }
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    val tickColour = MaterialTheme.colorScheme.onSurface

    fun turnTo(value: Float) {
        val lowest = (range.start - currentBase).toFloat()
        val highest = (range.endInclusive - currentBase).toFloat()
        val next = value.coerceIn(lowest, highest)
        // A tick for every step that passes the middle, a firm click on the major ones,
        // a knock on reaching either end.
        val before = floor((currentBase + turned) / step).toLong()
        val after = floor((currentBase + next) / step).toLong()
        if (next != value && turned != next) {
            haptics.limit()
        } else if (before != after) {
            haptics.detent(major = Math.floorMod(after, majorEvery.toLong()) == 0L)
        }
        turned = next
        if (turned != handed) {
            currentOnChange(currentBase + handed, currentBase + turned)
            handed = turned
        }
    }

    var spin by remember { mutableStateOf<Job?>(null) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                format(base + turned),
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = accent,
            )
            detail(base + turned)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .pointerInput(step) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        spin?.cancel()
                        busy = true
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var last = down.position.x
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val dx = change.position.x - last
                            last = change.position.x
                            // Dragging the drum left brings higher values to the middle.
                            if (dx != 0f) turnTo(turned - dx / tickPx * step.toFloat())
                            change.consume()
                        } while (change.pressed)
                        val velocity = -tracker.calculateVelocity().x / tickPx * step.toFloat()
                        spin = scope.launch {
                            // Spins on, slowing, then settles on a whole step with a little give.
                            if (abs(velocity) > step.toFloat()) {
                                AnimationState(turned, velocity).animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) {
                                    turnTo(value)
                                }
                            }
                            val whole = ((currentBase + turned) / step).roundToInt() * step - currentBase
                            animate(turned, whole.toFloat(), animationSpec = OrcaMotion.bouncy()) { value, _ -> turnTo(value) }
                            busy = false
                            currentOnSettled()
                        }
                    }
                },
        ) {
            val shown = base + turned
            val middle = size.width / 2f
            val radius = size.width / 2f
            val reach = (PI / 2 * radius / tickPx).toInt() + 1
            val first = floor(shown / step).toInt() - reach
            val lastTick = ceil(shown / step).toInt() + reach
            // The drum's shading: dark at its edges where it turns away, lit across the middle.
            drawRoundRect(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.22f),
                    0.25f to Color.Transparent,
                    0.75f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.22f),
                ),
                cornerRadius = CornerRadius(12.dp.toPx()),
            )
            for (k in first..lastTick) {
                val arc = ((k * step - shown) / step).toFloat() * tickPx
                val angle = arc / radius
                if (abs(angle) >= HALF_PI) continue
                val x = middle + radius * sin(angle)
                val facing = cos(angle)
                val major = k % majorEvery == 0
                val length = size.height * (if (major) 0.5f else 0.28f)
                drawLine(
                    tickColour.copy(alpha = (if (major) 0.85f else 0.45f) * facing),
                    Offset(x, (size.height - length) / 2f),
                    Offset(x, (size.height + length) / 2f),
                    strokeWidth = (if (major) 2.dp else 1.dp).toPx() * (0.5f + 0.5f * facing),
                    cap = StrokeCap.Round,
                )
                if (k % labelEvery == 0 && facing > 0.35f) {
                    val label = measurer.measure(format(k * step), labelStyle)
                    drawText(
                        label,
                        color = tickColour.copy(alpha = 0.6f * facing),
                        topLeft = Offset(x - label.size.width / 2f, size.height - label.size.height.toFloat()),
                    )
                }
            }
            // The mark the value is read at.
            drawRoundRect(
                accent,
                topLeft = Offset(middle - 1.5.dp.toPx(), 2.dp.toPx()),
                size = Size(3.dp.toPx(), size.height * 0.72f),
                cornerRadius = CornerRadius(1.5.dp.toPx()),
            )
        }
    }
}

private const val HALF_PI = (PI / 2).toFloat()

/** Between neighbouring ticks along the drum. */
private val TICK_SPACING = 10.dp
