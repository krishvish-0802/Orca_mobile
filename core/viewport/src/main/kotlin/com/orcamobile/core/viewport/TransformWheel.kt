package com.orcamobile.core.viewport

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.component.ValueWheel
import com.orcamobile.core.designsystem.glass.GlassSurface
import com.orcamobile.core.designsystem.glass.PillShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import com.orcamobile.core.model.Axis
import com.orcamobile.core.model.InstanceTransform
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Turning or sizing the selection with a thumbwheel: the axis to work on (and,
 * sizing, all three at once), then the wheel, its value read large over its
 * middle. [transform]: the selection's, for the values the wheel starts from.
 */
@Composable
internal fun TransformWheel(
    mode: HandleMode,
    transform: InstanceTransform?,
    surface: PlateSurfaceView,
    onEdited: () -> Unit,
    axisColours: List<Color>,
    modifier: Modifier = Modifier,
) {
    var rotateAxis by rememberSaveable { mutableIntStateOf(2) }
    var scaleAxis by rememberSaveable { mutableIntStateOf(-1) }
    val rotating = mode == HandleMode.ROTATE
    val axis = if (rotating) rotateAxis else scaleAxis
    val choices = if (rotating) listOf(0, 1, 2) else listOf(-1, 0, 1, 2)
    val accent by animateColorAsState(
        if (axis < 0) MaterialTheme.colorScheme.primary else axisColours[axis],
        OrcaMotion.smooth(),
        label = "axis",
    )
    GlassSurface(modifier = modifier, shape = RoundedCornerShape(28.dp), blur = false) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in choices) {
                    val colour = if (choice < 0) MaterialTheme.colorScheme.primary else axisColours[choice]
                    val chosen = choice == axis
                    GlassSurface(
                        shape = PillShape,
                        blur = false,
                        tint = if (chosen) colour.copy(alpha = 0.22f) else Color.Transparent,
                        onClick = { if (rotating) rotateAxis = choice else scaleAxis = choice },
                        modifier = if (chosen) Modifier.border(1.5.dp, colour, PillShape) else Modifier,
                    ) {
                        Text(
                            if (choice < 0) "All" else AXIS_LETTERS[choice],
                            style = MaterialTheme.typography.labelLarge,
                            color = if (chosen) colour else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            // A fresh wheel for each axis and mode, starting from that value.
            key(mode, axis) {
                val base = when {
                    transform == null -> if (rotating) 0.0 else 100.0
                    rotating -> transform.rotationDegrees[Axis.entries[axis]]
                    else -> transform.scale[Axis.entries[axis.coerceAtLeast(0)]] * 100
                }
                ValueWheel(
                    base = base,
                    onChange = { from, to ->
                        if (rotating) {
                            surface.rotateAbout(axis, ((to - from) * PI / 180).toFloat())
                        } else if (from > 0) {
                            surface.scaleAlong(axis, (to / from).toFloat())
                        }
                    },
                    onSettled = onEdited,
                    format = { if (rotating) "${trimmed(it)}°" else "${trimmed(it)} %" },
                    // Sizing, what the percent comes to: the length along the axis, or all three.
                    detail = { percent ->
                        val size = transform?.size
                        if (rotating || size == null || base <= 0) {
                            null
                        } else if (axis < 0) {
                            Axis.entries.joinToString(" × ") { String.format(Locale.ROOT, "%.1f", size[it] * percent / base) } + " mm"
                        } else {
                            millimetres(size[Axis.entries[axis]] * percent / base)
                        }
                    },
                    accent = accent,
                    labelEvery = if (rotating) 15 else 25,
                    range = if (rotating) -1e9..1e9 else MIN_SCALE_PERCENT..MAX_SCALE_PERCENT,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Whole numbers without a decimal point; the rest to one place. */
private fun trimmed(value: Double): String =
    if (abs(value - value.roundToLong()) < 0.05) value.roundToLong().toString() else String.format(Locale.ROOT, "%.1f", value)

private val AXIS_LETTERS = listOf("X", "Y", "Z")

private const val MIN_SCALE_PERCENT = 1.0
private const val MAX_SCALE_PERCENT = 10_000.0
