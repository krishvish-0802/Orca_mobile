package com.orcamobile.core.designsystem.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.haptics.rememberHaptics
import com.orcamobile.core.designsystem.theme.OrcaMotion
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How much of a page's bottom the floating tab bar covers (zero where there's
 * none): pages keep their last content above it.
 */
val LocalFloatingBarInset = staticCompositionLocalOf { 0.dp }

/** Whether a page wants the floating tab bar out of the way (full screen) for now. */
@Stable
class FloatingBarState {
    var hidden by mutableStateOf(false)
}

/** The floating tab bar's state, for a page to hide it while it goes full screen. */
val LocalFloatingBar = staticCompositionLocalOf { FloatingBarState() }

/** The pill shape: fully round ends. */
val PillShape = RoundedCornerShape(percent = 50)

/**
 * A screen's top bar, iOS style: no slab across the top, just the back button
 * and the actions floating as glass on either side and the title centred
 * between them (kept clear of both).
 */
@Composable
fun GlassTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        content = {
            GlassCluster { navigationIcon() }
            Box(contentAlignment = Alignment.Center) {
                ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) { title() }
            }
            GlassCluster { Row(verticalAlignment = Alignment.CenterVertically, content = actions) }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val navigation = measurables[0].measure(loose)
        val action = measurables[2].measure(loose)
        val gap = 8.dp.roundToPx()
        val side = maxOf(navigation.width, action.width)
        val titleWidth = (constraints.maxWidth - 2 * (side + gap)).coerceAtLeast(0)
        val titlePlaceable = measurables[1].measure(loose.copy(maxWidth = titleWidth))
        val height = maxOf(navigation.height, action.height, titlePlaceable.height, 52.dp.roundToPx())
        layout(constraints.maxWidth, height) {
            navigation.place(0, (height - navigation.height) / 2)
            action.place(constraints.maxWidth - action.width, (height - action.height) / 2)
            titlePlaceable.place((constraints.maxWidth - titlePlaceable.width) / 2, (height - titlePlaceable.height) / 2)
        }
    }
}

/** Glass behind [content], or nothing at all where [content] shows nothing. */
@Composable
private fun GlassCluster(content: @Composable () -> Unit) {
    SubcomposeLayout { constraints ->
        val inner = subcompose("content", content).map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = inner.maxOfOrNull { it.width } ?: 0
        val height = inner.maxOfOrNull { it.height } ?: 0
        if (width == 0 || height == 0) return@SubcomposeLayout layout(0, 0) {}
        val padding = 2.dp.roundToPx()
        val w = width + 2 * padding
        val h = height + 2 * padding
        val glass = subcompose("glass") {
            Box(Modifier.glass(PillShape))
        }.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) }
        layout(w, h) {
            glass.forEach { it.place(0, 0) }
            inner.forEach { it.place(padding, padding) }
        }
    }
}

/** A tab of a [GlassTabBar]. */
data class GlassTab(val label: String, val icon: ImageVector)

/**
 * The floating glass tab bar: a pill of tabs with a lens over the chosen one
 * that glides between tabs, stretching as it goes and settling with a bounce.
 * A finger can drag the lens along the bar; it picks the tab it's let go on.
 * [source]: what the bar frosts (the pages under it).
 */
@Composable
fun GlassTabBar(
    tabs: List<GlassTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    source: GlassSource? = LocalGlassBackdrop.current,
) {
    GlassSurface(modifier = modifier.height(64.dp), shape = PillShape, source = source) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(4.dp)) {
            val tabWidth = maxWidth / tabs.size.coerceAtLeast(1)
            val tabPx = with(LocalDensity.current) { tabWidth.toPx() }
            val lens = remember { Animatable(selected * tabPx) }
            val scope = rememberCoroutineScope()
            val haptics = rememberHaptics()
            var shownTab by remember { mutableIntStateOf(selected) }
            LaunchedEffect(selected) {
                if (selected != shownTab) haptics.select()
                shownTab = selected
            }
            LaunchedEffect(selected, tabPx) { lens.animateTo(selected * tabPx, OrcaMotion.bouncy()) }
            // A tick each time a dragged lens moves over another tab.
            var under by remember { mutableIntStateOf(selected) }
            Box(
                Modifier
                    .offset { IntOffset(lens.value.roundToInt(), 0) }
                    .width(tabWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        // Stretched along the way by its speed, squashed a little to keep its volume
                        // (read each frame: the position is read too, so this follows it).
                        lens.value
                        val stretch = 1f + (abs(lens.velocity) / (tabPx * 10f)).coerceAtMost(0.35f)
                        scaleX = stretch
                        scaleY = 1f / sqrt(stretch)
                    }
                    .glass(PillShape, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), blur = false),
            )
            Row(
                Modifier
                    .fillMaxSize()
                    .pointerInput(tabs.size, tabPx) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                val nearest = (lens.value / tabPx).roundToInt().coerceIn(0, tabs.lastIndex)
                                onSelect(nearest)
                                scope.launch { lens.animateTo(nearest * tabPx, OrcaMotion.bouncy()) }
                            },
                        ) { change, amount ->
                            change.consume()
                            val next = (lens.value + amount).coerceIn(-tabPx * 0.15f, tabPx * (tabs.lastIndex + 0.15f))
                            val over = (next / tabPx).roundToInt().coerceIn(0, tabs.lastIndex)
                            if (over != under) {
                                under = over
                                haptics.tick()
                            }
                            scope.launch { lens.snapTo(next) }
                        }
                    },
            ) {
                tabs.forEachIndexed { index, tab ->
                    val chosen = index == selected
                    val colour by animateColorAsState(
                        if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        OrcaMotion.snappy(),
                        label = "tab",
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pressBounce(interaction, pressedScale = 0.88f, feel = false)
                            .selectable(selected = chosen, interactionSource = interaction, indication = null, role = Role.Tab) { onSelect(index) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = colour, modifier = Modifier.size(22.dp))
                        Text(tab.label, color = colour, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
