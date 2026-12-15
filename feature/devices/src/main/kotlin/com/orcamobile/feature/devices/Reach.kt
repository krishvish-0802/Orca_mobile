package com.orcamobile.feature.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.theme.OctagonShape
import com.orcamobile.core.model.PrinterReach
import com.orcamobile.core.model.PrinterState

/** "Remote", on a printer reached from away through a VPN; nothing otherwise. */
@Composable
internal fun ReachTag(reach: PrinterReach, modifier: Modifier = Modifier) {
    if (reach != PrinterReach.REMOTE) return
    Surface(modifier = modifier, shape = OctagonShape, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Text(
            stringResource(R.string.devices_remote),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** Whether a printer that can't be reached is out of reach because the phone is away from home. */
internal fun awayFromIt(state: PrinterState?, reach: PrinterReach): Boolean = reach == PrinterReach.AWAY && state?.online != true

/** Away from home with no way to the printer: says so, and how to reach it from anywhere. */
@Composable
internal fun AwayNotice(onSetUp: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(stringResource(R.string.devices_away), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onSetUp) { Text(stringResource(R.string.devices_away_set_up)) }
    }
}
