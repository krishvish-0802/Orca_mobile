package com.orcamobile.feature.prepare

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.icon.OrcaIcons
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import kotlinx.coroutines.launch

/**
 * The plate's dock: a pane of glass over the bottom of the plate. Folded, it's
 * a grip, a line saying what prints it ([summary]) and [bar] (slicing);
 * pulled up (or tapped), [content] (presets, the object's or the tool's
 * panel) opens above the bar with a bounce. Dragged, it gives like rubber and
 * springs back. [onFolded]: its folded height in pixels, the room the plate
 * leaves for it.
 */
@Composable
internal fun Dock(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    summary: String,
    onFolded: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Standing at the plate's side (landscape): always open, its content scrolling between the line and the bar. */
    side: Boolean = false,
    /** At the foot, opened: its height at most (the plate keeps the rest); its content scrolls past it. */
    maxHeight: Dp = Dp.Infinity,
    /** A tap on the line saying what prints it: the way to change that (set once, changed rarely). */
    onSummary: (() -> Unit)? = null,
    bar: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (side) {
        SideDock(summary, onSummary, modifier, bar, content)
        return
    }
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOpen by rememberUpdatedState(open)
    val setOpen by rememberUpdatedState(onOpenChange)
    val threshold = with(LocalDensity.current) { 36.dp.toPx() }
    val padding = with(LocalDensity.current) { 12.dp.roundToPx() }
    var grip by remember { mutableIntStateOf(0) }
    val haptics = rememberHaptics()
    var settled by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        // A thud as it opens or folds (not when first shown).
        if (open != settled) haptics.snap()
        settled = open
    }
    var slice by remember { mutableIntStateOf(0) }
    // Up to open, down to fold; let go, and it springs back into place.
    val drag = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = {
                val moved = pull.value
                if (moved < -threshold && !currentOpen) setOpen(true)
                if (moved > threshold && currentOpen) setOpen(false)
                scope.launch { pull.animateTo(0f, OrcaMotion.bouncy()) }
            },
            onDragCancel = { scope.launch { pull.animateTo(0f, OrcaMotion.bouncy()) } },
        ) { change, amount ->
            change.consume()
            // A tick as the pull goes far enough to open or fold it on letting go.
            val far = kotlin.math.abs(pull.value) >= threshold
            if (!far && kotlin.math.abs(pull.value + amount * 0.5f) >= threshold) haptics.tick()
            // Rubber: it follows the finger less the further it goes.
            val resistance = 0.5f / (1f + kotlin.math.abs(pull.value) / (threshold * 4f))
            scope.launch { pull.snapTo(pull.value + amount * resistance) }
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                // Pulled down, it slides; pulled up, it stretches from its foot.
                val moved = pull.value
                translationY = moved.coerceAtLeast(0f)
                transformOrigin = TransformOrigin(0.5f, 1f)
                scaleY = if (moved < 0f && size.height > 0f) 1f + (-moved / size.height).coerceAtMost(0.08f) else 1f
            }
            // No pane of its own: it stands on the plate's frost, which comes on gradually above it.
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .onSizeChanged {
                    grip = it.height
                    onFolded(grip + slice + 2 * padding)
                }
                .then(drag)
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { onOpenChange(!open) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .padding(bottom = 6.dp)
                    .size(width = 36.dp, height = 5.dp)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), OctagonShape),
            )
            SummaryLine(summary, onSummary, maxLines = 1, modifier = Modifier.padding(bottom = 6.dp))
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(OrcaMotion.bouncy(), expandFrom = Alignment.Bottom) + fadeIn(OrcaMotion.smooth()),
            exit = shrinkVertically(OrcaMotion.smooth(), shrinkTowards = Alignment.Bottom) + fadeOut(OrcaMotion.smooth()),
        ) {
            val room = with(LocalDensity.current) { maxHeight - (grip + slice + 2 * padding).toDp() - 10.dp }
            Column(
                Modifier
                    .then(if (room.isFinite) Modifier.heightIn(max = room.coerceAtLeast(0.dp)) else Modifier)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
        Box(
            Modifier.onSizeChanged {
                slice = it.height
                onFolded(grip + slice + 2 * padding)
            },
        ) { bar() }
    }
}

/** The dock standing at the plate's left: what prints, then its content (scrolling), the slice bar at its foot. */
@Composable
private fun SideDock(
    summary: String,
    onSummary: (() -> Unit)?,
    modifier: Modifier,
    bar: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SummaryLine(summary, onSummary, maxLines = 2)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
        bar()
    }
}

/** What prints it, small; with [onSummary], a tap (and a tune mark) changes it. */
@Composable
private fun SummaryLine(summary: String, onSummary: (() -> Unit)?, maxLines: Int, modifier: Modifier = Modifier) {
    val colour = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .clip(OctagonShape)
            .then(if (onSummary != null) Modifier.clickable(role = Role.Button, onClick = onSummary) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (onSummary != null) Icon(OrcaIcons.Tune, contentDescription = null, tint = colour, modifier = Modifier.size(16.dp))
        Text(
            summary,
            style = MaterialTheme.typography.labelMedium,
            color = colour,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** What prints, in a line: printer, process and the first filament. */
@Composable
internal fun dockSummary(state: PrepareUiState): String {
    val choices = state.choices
    return listOfNotNull(choices.printer, choices.process, choices.slots.firstOrNull()?.preset ?: choices.filament)
        .joinToString("  ·  ")
}
