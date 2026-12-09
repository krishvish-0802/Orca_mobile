package com.orcamobile.feature.home.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.component.FitColumn
import com.orcamobile.core.designsystem.component.StatusCard
import com.orcamobile.core.designsystem.component.TextButton
import com.orcamobile.core.designsystem.glass.GlassTopBar
import com.orcamobile.feature.home.R

/**
 * About OM Slicer: what it is, which build, what it's made from, and under
 * what licence. OM Slicer carries OrcaSlicer's engine, which is under the GNU
 * AGPL v3; so is the app, and this screen is where a user finds that out and
 * where to get the source (as the licence asks).
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val build = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        }.getOrDefault("")
    }
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.about_back))
                    }
                },
            )
        },
    ) { padding ->
        FitColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(R.string.about_mark),
                    style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Black),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(stringResource(R.string.about_name), style = MaterialTheme.typography.titleLarge)
                if (build.isNotEmpty()) {
                    Text(
                        stringResource(R.string.about_build, build),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            StatusCard(title = stringResource(R.string.about_engine_title)) {
                Text(stringResource(R.string.about_engine_body), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { links.openUri(ORCASLICER_SOURCE) }) { Text(stringResource(R.string.about_engine_link)) }
            }
            StatusCard(title = stringResource(R.string.about_licence_title)) {
                Text(stringResource(R.string.about_licence_body), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { links.openUri(APP_SOURCE) }) { Text(stringResource(R.string.about_source_link)) }
                TextButton(onClick = { links.openUri(AGPL_TEXT) }) { Text(stringResource(R.string.about_licence_link)) }
            }
            StatusCard(title = stringResource(R.string.about_libraries_title)) {
                Text(stringResource(R.string.about_libraries_body), style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                stringResource(R.string.about_warranty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
        }
    }
}

/** Where OM Slicer's own source is, OrcaSlicer's, and the licence's text. */
private const val APP_SOURCE = "https://github.com/krishvish-0802/Orca_mobile"
private const val ORCASLICER_SOURCE = "https://github.com/SoftFever/OrcaSlicer"
private const val AGPL_TEXT = "https://www.gnu.org/licenses/agpl-3.0.html"
