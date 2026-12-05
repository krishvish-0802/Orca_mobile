package com.orcamobile.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
 * Text tabs with an underline under the chosen one, centred as a group (see
 * [CenteredScrollRow]); the chosen tab is scrolled into view.
 */
@Composable
fun CenteredTabs(
    titles: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        // Keep the chosen tab in view as it changes.
        LaunchedEffect(selected, titles.size) {
            val max = scroll.maxValue
            // Unknown (Int.MAX_VALUE) until laid out; nothing to scroll when all fit.
            if (titles.size > 1 && max in 1 until Int.MAX_VALUE) {
                scroll.animateScrollTo((max.toLong() * selected / (titles.size - 1)).toInt())
            }
        }
        Row(
            Modifier.horizontalScroll(scroll).widthIn(min = width).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        ) {
            titles.forEachIndexed { index, title ->
                val chosen = index == selected
                val colour by animateColorAsState(
                    if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    label = "tab",
                )
                // As wide as its title, so the underline below has a width to fill.
                Column(
                    Modifier
                        .width(IntrinsicSize.Max)
                        .selectable(selected = chosen, role = Role.Tab, onClick = { onSelect(index) })
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        title,
                        color = colour,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 12.dp, bottom = 10.dp),
                    )
                    Box(
                        Modifier
                            .height(3.dp)
                            .fillMaxWidth()
                            .background(if (chosen) colour else Color.Transparent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                    )
                }
            }
        }
    }
}
