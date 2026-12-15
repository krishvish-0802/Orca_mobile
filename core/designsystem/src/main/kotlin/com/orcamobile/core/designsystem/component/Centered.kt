package com.orcamobile.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.glass.glass
import com.orcamobile.core.designsystem.glass.pressBounce
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.designsystem.theme.OrcaMotion
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A row that sits centred when its items fit and scrolls, edge to edge, when
 * they don't: tabs, chips and preset pickers never hang off to one side.
 */
@Composable
fun CenteredScrollRow(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                // At least as wide as the space, so items that fit sit in its middle.
                .widthIn(min = maxWidth)
                .padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
            verticalAlignment = verticalAlignment,
            content = content,
        )
    }
}

/**
 * Tabs on a glass track, centred as a group (see [CenteredScrollRow]), a lens
 * behind the chosen one that glides and stretches to the next with a bounce;
 * the chosen tab is scrolled into view.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CenteredTabs(
    titles: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val requesters = remember(titles.size) { List(titles.size) { BringIntoViewRequester() } }
    val left = remember { Animatable(0f) }
    val width = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    var shown by remember { mutableIntStateOf(selected) }
    LaunchedEffect(selected) {
        if (selected != shown) haptics.select()
        shown = selected
    }
    val target = bounds[selected]
    LaunchedEffect(selected, target) {
        val (x, w) = target ?: return@LaunchedEffect
        if (!placed) {
            left.snapTo(x)
            width.snapTo(w)
            placed = true
        } else {
            launch { left.animateTo(x, OrcaMotion.bouncy()) }
            launch { width.animateTo(w, OrcaMotion.bouncy()) }
        }
        requesters.getOrNull(selected)?.bringIntoView()
    }
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Box(
            Modifier.horizontalScroll(scroll).widthIn(min = maxWidth).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.glass(OctagonShape, blur = false).padding(4.dp)) {
                if (placed) {
                    Box(
                        Modifier
                            .offset { IntOffset(left.value.roundToInt(), 0) }
                            .width(with(LocalDensity.current) { width.value.toDp() })
                            .height(36.dp)
                            .glass(OctagonShape, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), blur = false),
                    )
                }
                Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                    titles.forEachIndexed { index, title ->
                        val chosen = index == selected
                        val colour by animateColorAsState(
                            if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            OrcaMotion.snappy(),
                            label = "tab",
                        )
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .bringIntoViewRequester(requesters[index])
                                .onPlaced { coordinates ->
                                    bounds[index] = coordinates.positionInParent().x to coordinates.size.width.toFloat()
                                }
                                .pressBounce(interaction, pressedScale = 0.9f, feel = false)
                                .selectable(selected = chosen, interactionSource = interaction, indication = null, role = Role.Tab) { onSelect(index) }
                                .fillMaxHeight()
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(title, color = colour, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
