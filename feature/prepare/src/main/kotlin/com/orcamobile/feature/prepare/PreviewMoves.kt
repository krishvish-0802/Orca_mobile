package com.orcamobile.feature.prepare

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.glass.GlassIconButton
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.icon.OrcaIcons
import com.orcamobile.core.model.PreviewId
import com.orcamobile.core.model.ToolpathFeature
import com.orcamobile.core.model.ToolpathPoint
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The preview's moves, as the desktop's horizontal slider: how far through the top
 * shown layer the print has got ([position], 0..1, 1 for the whole layer), whether
 * it's playing, the move it ends at, and a line tapped on the plate. UI state only:
 * it changes every frame while playing, so it stays out of the view model.
 */
@Stable
internal class PreviewMoves {
    var position by mutableFloatStateOf(1f)
    var playing by mutableStateOf(false)

    /** The move the shown print ends at; null at the layer's end. */
    var current by mutableStateOf<ToolpathPoint?>(null)

    /** The line tapped on the plate, shown in a card until closed or the view changes. */
    var picked by mutableStateOf<ToolpathPoint?>(null)

    /** The layers were changed by hand: the whole top layer shows again. */
    fun layersMoved() {
        playing = false
        position = 1f
        picked = null
    }

    /** The move slider was dragged. */
    fun scrub(to: Float) {
        playing = false
        position = to.coerceIn(0f, 1f)
        picked = null
    }

    fun togglePlay() {
        picked = null
        if (playing) {
            playing = false
        } else {
            // From the start of the layer when it's shown whole.
            if (position >= 1f) position = 0f
            playing = true
        }
    }
}

/** A fresh state for each sliced result. */
@Composable
internal fun rememberPreviewMoves(preview: PreviewId?): PreviewMoves = remember(preview) { PreviewMoves() }

/** How long a layer plays, s: its print time sped up, and never too quick to follow or too slow to watch. */
internal fun layerPlaySeconds(layerTimeSeconds: Float?): Float =
    ((layerTimeSeconds ?: DEFAULT_LAYER_SECONDS * PLAY_SPEEDUP) / PLAY_SPEEDUP).coerceIn(MIN_LAYER_PLAY_SECONDS, MAX_LAYER_PLAY_SECONDS)

/** Where the play head is after [elapsedSeconds] more of a layer that plays in [layerSeconds]; 1 or more is its end. */
internal fun playStep(position: Float, elapsedSeconds: Float, layerSeconds: Float): Float =
    position + elapsedSeconds / layerSeconds.coerceAtLeast(MIN_LAYER_PLAY_SECONDS)

/**
 * Plays the print while [PreviewMoves.playing]: through the top layer's moves, then on
 * up a layer ([onNextLayer] with the layer to show on top), stopping at the last.
 */
@Composable
internal fun MovePlayback(moves: PreviewMoves, layers: IntRange, layerCount: Int, onNextLayer: (Int) -> Unit) {
    val top by rememberUpdatedState(layers.last)
    val nextLayer by rememberUpdatedState(onNextLayer)
    LaunchedEffect(moves, moves.playing) {
        if (!moves.playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        // The layer asked for at the end of the one before: its moves start once it's shown,
        // so the old layer never flashes cut back to its start.
        var awaiting: Int? = null
        while (moves.playing) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1_000_000_000f
            last = now
            val wanted = awaiting
            if (wanted != null) {
                if (top >= wanted) {
                    moves.position = 0f
                    awaiting = null
                }
                continue
            }
            val next = playStep(moves.position, seconds, layerPlaySeconds(moves.current?.layerTimeSeconds))
            when {
                next < 1f -> moves.position = next
                top < layerCount - 1 -> {
                    moves.position = 1f
                    awaiting = top + 1
                    nextLayer(top + 1)
                }
                else -> {
                    moves.position = 1f
                    moves.playing = false
                }
            }
        }
    }
}

/** The move slider with its play button, and what the move it ends at prints. */
@Composable
internal fun MoveControls(moves: PreviewMoves, multiFilament: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassIconButton(
            icon = if (moves.playing) OrcaIcons.Pause else Icons.Filled.PlayArrow,
            contentDescription = stringResource(if (moves.playing) R.string.prepare_moves_pause else R.string.prepare_moves_play),
            onClick = moves::togglePlay,
            size = 40.dp,
        )
        Slider(
            value = moves.position,
            onValueChange = moves::scrub,
            modifier = Modifier.weight(1f),
        )
    }
    val current = moves.current
    Text(
        if (current != null) moveSummary(current, multiFilament) else stringResource(R.string.prepare_moves_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** One line on what a move prints: its line type, speed, flow and time into the print. */
@Composable
private fun moveSummary(point: ToolpathPoint, multiFilament: Boolean): String = listOfNotNull(
    stringResource(point.labelRes()),
    stringResource(R.string.prepare_point_speed_value, decimal(point.speed, 0)),
    stringResource(R.string.prepare_point_flow_value, decimal(point.flow, 1)).takeIf { !point.travel },
    stringResource(R.string.prepare_point_filament_value, point.extruder + 1).takeIf { multiFilament },
    duration(point.elapsedSeconds),
).joinToString(" · ")

/** What a line tapped on the plate prints, as the desktop's preview tells it. */
@Composable
internal fun ToolpathInfoCard(point: ToolpathPoint?, multiFilament: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    // Kept while it fades out.
    var shown by remember { mutableStateOf(point) }
    if (point != null) shown = point
    AnimatedVisibility(visible = point != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        val p = shown ?: return@AnimatedVisibility
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .glass(MaterialTheme.shapes.large, blur = false)
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(p.labelRes()),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.prepare_point_close),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            val facts = buildList {
                add(
                    R.string.prepare_point_speed to if (p.actualSpeed > 0f && (p.actualSpeed - p.speed) < -0.5f) {
                        stringResource(R.string.prepare_point_speed_reached, decimal(p.speed, 0), decimal(p.actualSpeed, 0))
                    } else {
                        stringResource(R.string.prepare_point_speed_value, decimal(p.speed, 0))
                    },
                )
                if (!p.travel) {
                    add(R.string.prepare_point_flow to stringResource(R.string.prepare_point_flow_value, decimal(p.flow, 1)))
                    val line = stringResource(R.string.prepare_point_line_value, decimal(p.width, 2), decimal(p.height, 2))
                    add(R.string.prepare_point_line to line)
                }
                add(R.string.prepare_point_layer to stringResource(R.string.prepare_point_layer_value, p.layer + 1, decimal(p.layerZ, 2)))
                add(R.string.prepare_point_layer_time to duration(p.layerTimeSeconds))
                add(R.string.prepare_point_elapsed to duration(p.elapsedSeconds))
                add(R.string.prepare_point_fan to stringResource(R.string.prepare_point_fan_value, p.fanPercent.roundToInt()))
                if (p.temperature > 0f) {
                    val nozzle = stringResource(R.string.prepare_point_temperature_value, p.temperature.roundToInt())
                    add(R.string.prepare_point_temperature to nozzle)
                }
                if (multiFilament) add(R.string.prepare_point_filament to (p.extruder + 1).toString())
            }
            // Two columns of label and value: the card stays short over the plate.
            facts.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 4.dp)) {
                    pair.forEach { (label, value) -> Fact(stringResource(label), value, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(end = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun duration(seconds: Float): String {
    val total = seconds.roundToInt().coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val rest = total % 60
    return when {
        hours > 0 -> stringResource(R.string.prepare_duration_hours, hours, minutes)
        minutes > 0 -> stringResource(R.string.prepare_duration_minutes, minutes, rest)
        else -> stringResource(R.string.prepare_duration_seconds, rest)
    }
}

private fun decimal(value: Float, places: Int): String = String.format(Locale.ROOT, "%.${places}f", value)

@StringRes
private fun ToolpathPoint.labelRes(): Int = if (travel) R.string.prepare_feature_travel else feature.labelRes()

@StringRes
internal fun ToolpathFeature.labelRes(): Int = when (this) {
    ToolpathFeature.None -> R.string.prepare_feature_other
    ToolpathFeature.InnerWall -> R.string.prepare_feature_inner_wall
    ToolpathFeature.OuterWall -> R.string.prepare_feature_outer_wall
    ToolpathFeature.OverhangWall -> R.string.prepare_feature_overhang_wall
    ToolpathFeature.SparseInfill -> R.string.prepare_feature_sparse_infill
    ToolpathFeature.InternalSolidInfill -> R.string.prepare_feature_internal_solid_infill
    ToolpathFeature.TopSurface -> R.string.prepare_feature_top_surface
    ToolpathFeature.Ironing -> R.string.prepare_feature_ironing
    ToolpathFeature.Bridge -> R.string.prepare_feature_bridge
    ToolpathFeature.GapFill -> R.string.prepare_feature_gap_fill
    ToolpathFeature.Skirt -> R.string.prepare_feature_skirt
    ToolpathFeature.Support -> R.string.prepare_feature_support
    ToolpathFeature.SupportInterface -> R.string.prepare_feature_support_interface
    ToolpathFeature.PrimeTower -> R.string.prepare_feature_prime_tower
    ToolpathFeature.Custom -> R.string.prepare_feature_custom
    ToolpathFeature.BottomSurface -> R.string.prepare_feature_bottom_surface
    ToolpathFeature.InternalBridge -> R.string.prepare_feature_internal_bridge
    ToolpathFeature.Brim -> R.string.prepare_feature_brim
    ToolpathFeature.SupportTransition -> R.string.prepare_feature_support_transition
    ToolpathFeature.Mixed -> R.string.prepare_feature_mixed
}

/** A layer plays its print time this many times faster... */
private const val PLAY_SPEEDUP = 20f

/** ...as when a layer's time isn't known yet, a layer of this long. */
private const val DEFAULT_LAYER_SECONDS = 3f
private const val MIN_LAYER_PLAY_SECONDS = 1.5f
private const val MAX_LAYER_PLAY_SECONDS = 8f
