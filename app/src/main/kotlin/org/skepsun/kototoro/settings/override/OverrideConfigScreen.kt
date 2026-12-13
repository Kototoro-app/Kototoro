package org.skepsun.kototoro.settings.override

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.settings.compose.SettingsActionPreference
import org.skepsun.kototoro.settings.compose.SettingsContentHorizontalPadding
import org.skepsun.kototoro.settings.compose.SettingsItemGroup
import org.skepsun.kototoro.settings.compose.SettingsPreferenceGroup
import org.skepsun.kototoro.settings.compose.SettingsTopBarScaffold

@Composable
internal fun OverrideConfigScreen(
    mangaTitle: String,
    coverRequest: ImageRequest?,
    initialName: String,
    canResetCover: Boolean,
    isDataReady: Boolean,
    isLoading: Boolean,
    errorMessage: String?,
    onSave: (String) -> Unit,
    onPickFile: () -> Unit,
    onPickPage: (() -> Unit)?,
    onResetCover: () -> Unit,
    onNavigateUp: () -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val enabled = isDataReady && !isLoading

    SettingsTopBarScaffold(
        title = stringResource(R.string.edit),
        onNavigateUp = onNavigateUp,
        actions = {
            Button(
                enabled = enabled,
                onClick = { onSave(name.trim()) },
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(stringResource(R.string.save))
            }
        },
    ) { contentPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(contentPadding).navigationBarsPadding().imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = SettingsContentHorizontalPadding, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsItemGroup(itemCount = 1) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it.take(120) },
                            modifier = Modifier.fillMaxWidth().tvTextInputFocusEscape(),
                            label = { Text(stringResource(R.string.name)) },
                            placeholder = { Text(mangaTitle) },
                            trailingIcon = if (name.isNotEmpty()) {
                                {
                                    IconButton(
                                        enabled = enabled,
                                        onClick = { name = "" },
                                        modifier = Modifier.tvIconButtonRing(),
                                    ) {
                                        Icon(Icons.Default.Clear, stringResource(R.string.reset))
                                    }
                                }
                            } else {
                                null
                            },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Done,
                            ),
                        )
                        Text(
                            text = stringResource(R.string.content_override_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                SettingsPreferenceGroup(title = stringResource(R.string.change_cover)) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = coverRequest,
                                contentDescription = null,
                                modifier = Modifier
                                    .width(108.dp)
                                    .aspectRatio(13f / 18f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentScale = ContentScale.Crop,
                                placeholder = painterResource(R.drawable.ic_placeholder),
                                error = painterResource(R.drawable.ic_placeholder),
                                fallback = painterResource(R.drawable.ic_placeholder),
                            )
                        }
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.pick_custom_file),
                            iconRes = R.drawable.ic_folder_file,
                            enabled = enabled,
                            onClick = onPickFile,
                        )
                    }
                    if (onPickPage != null) {
                        item {
                            SettingsActionPreference(
                                title = stringResource(R.string.pick_manga_page),
                                iconRes = R.drawable.ic_grid,
                                enabled = enabled,
                                onClick = onPickPage,
                            )
                        }
                    }
                    if (canResetCover) {
                        item {
                            SettingsActionPreference(
                                title = stringResource(R.string.use_default_cover),
                                iconRes = R.drawable.ic_revert,
                                enabled = enabled,
                                showChevron = false,
                                onClick = onResetCover,
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OverrideConfigScreenPreview() {
    MaterialTheme {
        OverrideConfigScreen(
            mangaTitle = "Sample title",
            coverRequest = null,
            initialName = "",
            canResetCover = true,
            isDataReady = true,
            isLoading = false,
            errorMessage = null,
            onSave = {},
            onPickFile = {},
            onPickPage = {},
            onResetCover = {},
            onNavigateUp = {},
        )
    }
}
