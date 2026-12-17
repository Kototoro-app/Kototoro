package org.skepsun.kototoro.details.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.details.data.DetailsCoverChoice
import org.skepsun.kototoro.details.data.DetailsCoverOptions
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

@Composable
internal fun DetailsCoverChooser(
    options: DetailsCoverOptions,
    content: Content?,
    metadataService: ScrobblerService?,
    onDismiss: () -> Unit,
    onConfirm: (DetailsCoverChoice) -> Unit,
    onEdit: () -> Unit,
) {
    var selected by rememberSaveable(options.workId) {
        mutableStateOf(options.choice.takeIf(options::supports) ?: DetailsCoverChoice.AUTOMATIC)
    }
    val context = LocalContext.current
    val readingName = content?.source?.let { rememberResolvedSourceTitle(it) }
    val metadataName = metadataService?.let { stringResource(it.titleResId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.change_cover)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (choice in DetailsCoverChoice.entries) {
                    if (!options.supports(choice)) continue
                    val (title, subtitle, image) = when (choice) {
                        DetailsCoverChoice.AUTOMATIC ->
                            Triple(stringResource(R.string.details_cover_automatic), null, options.automatic)
                        DetailsCoverChoice.READING_SOURCE ->
                            Triple(stringResource(R.string.details_cover_reading_source), readingName, options.readingSource)
                        DetailsCoverChoice.METADATA_PROVIDER ->
                            Triple(stringResource(R.string.details_cover_metadata_provider), metadataName, options.metadataProvider)
                    }
                    val url = image?.primary
                    val selectedRow = selected == choice
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (selectedRow) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surface,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .selectable(selected = selectedRow, role = Role.RadioButton, onClick = { selected = choice })
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                AsyncImage(
                                    model = url?.let {
                                        ImageRequest.Builder(context).data(it).apply {
                                            if (choice == DetailsCoverChoice.READING_SOURCE ||
                                                url == options.readingSource?.primary
                                            ) mangaExtra(content)
                                        }.build()
                                    },
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.width(36.dp).height(48.dp),
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.bodyMedium)
                                if (!subtitle.isNullOrBlank()) {
                                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            RadioButton(selected = selectedRow, onClick = null)
                        }
                    }
                }
                TextButton(onClick = onEdit) {
                    Text(stringResource(R.string.details_cover_custom))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = options.supports(selected),
                onClick = { onConfirm(selected) },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
