package com.orcamobile.feature.prepare

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.orcamobile.core.designsystem.component.PrimaryPillButton
import com.orcamobile.core.designsystem.component.TonalPillButton
import com.orcamobile.core.model.PrimitiveShape

/** The shapes offered as new objects, in the desktop's order (the slab is a part's, sized to its object). */
private val NEW_SHAPES = PrimitiveShape.entries.filter { it != PrimitiveShape.SLAB }

/** Asks for model files on the phone (several at once) and hands their uris on. */
@Composable
internal fun rememberModelFilePicker(onPicked: (List<String>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onPicked(uris.map { it.toString() })
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/** What to add: a model from the phone, or a shape. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddChoices(onPickFiles: () -> Unit, onShape: (PrimitiveShape) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PrimaryPillButton(
            text = stringResource(R.string.prepare_add_from_phone),
            onClick = onPickFiles,
            icon = Icons.Filled.Add,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.prepare_add_shape),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (shape in NEW_SHAPES) TonalPillButton(text = stringResource(shapeLabel(shape)), onClick = { onShape(shape) })
        }
    }
}

/**
 * The empty plate's invitation, in its middle: add a model from the phone or
 * a shape to start with.
 */
@Composable
internal fun EmptyPlateCard(onIntent: (PrepareIntent) -> Unit, modifier: Modifier = Modifier) {
    val pick = rememberModelFilePicker { onIntent(PrepareIntent.AddFiles(it)) }
    // No card: the choices stand on the plate's frost, the plate clear above them.
    Box(modifier.widthIn(max = 460.dp)) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.prepare_empty_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.prepare_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            AddChoices(onPickFiles = pick, onShape = { onIntent(PrepareIntent.AddShape(it)) })
        }
    }
}

/** Adding to the plate: a model from the phone or a shape. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddObjectsSheet(onIntent: (PrepareIntent) -> Unit, onDismiss: () -> Unit) {
    val pick = rememberModelFilePicker {
        onDismiss()
        onIntent(PrepareIntent.AddFiles(it))
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.prepare_add_title), style = MaterialTheme.typography.titleLarge)
            AddChoices(
                onPickFiles = pick,
                onShape = {
                    onDismiss()
                    onIntent(PrepareIntent.AddShape(it))
                },
            )
        }
    }
}
