package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.FilledIconButton
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.settings.rememberSyncedSearchFieldValue
import org.skepsun.kototoro.core.ui.theme.LocalBackgroundStyle

private val SearchBarHeight = 48.dp
private val SearchPillShape = RoundedCornerShape(24.dp)

@Composable
fun searchPillColor(): Color {
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    return if (LocalBackgroundStyle.current.usesArtworkBackdrop) color.copy(alpha = 1f) else color
}

/**
 * The header of the results screen and of the typing overlay: back button and search pill. Searches are
 * submitted with the keyboard's Search action; only a TV, driven by a remote, gets a button beside the pill.
 * The row stays within the 56dp that keeps it above the space switcher's dock handle.
 *
 * @param fieldModifier focus behaviour of the text field.
 * @param backContainer lets a host put its own chrome behind the back button.
 */
@Composable
fun SearchPillTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onBackClick: () -> Unit,
    onSubmit: () -> Unit,
    placeholder: String,
    submitEnabled: Boolean,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    pillColor: Color = searchPillColor(),
    isLoading: Boolean = false,
    pillContainer: (@Composable (Modifier, @Composable () -> Unit) -> Unit)? = null,
    backContainer: @Composable (@Composable () -> Unit) -> Unit = { it() },
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 4.dp, end = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        backContainer {
            IconButton(
                onClick = onBackClick,
                modifier = Modifier
                    .size(SearchBarHeight)
                    .tvFocusable(shape = CircleShape, addFocusTarget = false),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        }
        SearchPillField(
            value = query,
            onValueChange = onQueryChange,
            onSubmit = onSubmit,
            placeholder = placeholder,
            color = pillColor,
            isLoading = isLoading,
            pillContainer = pillContainer,
            showFocusRing = isTv,
            modifier = Modifier.weight(1f).then(fieldModifier),
        )
        if (isTv) {
            FilledIconButton(
                onClick = onSubmit,
                enabled = submitEnabled,
                modifier = Modifier
                    .size(SearchBarHeight)
                    .tvFocusable(shape = CircleShape, addFocusTarget = false),
            ) {
                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search))
            }
        }
    }
}

@Composable
private fun SearchPillField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    placeholder: String,
    color: Color,
    isLoading: Boolean,
    pillContainer: (@Composable (Modifier, @Composable () -> Unit) -> Unit)?,
    showFocusRing: Boolean,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val fieldState = rememberSyncedSearchFieldValue(value)
    val currentText = fieldState.value.text
    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        value = fieldState.value,
        onValueChange = { fieldState.onValueChange(it, onValueChange) },
        modifier = modifier
            .height(SearchBarHeight)
            .onFocusChanged { isFocused = it.isFocused },
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        decorationBox = { innerTextField ->
            val focusBorder = if (showFocusRing && isFocused) {
                Modifier.border(2.dp, MaterialTheme.colorScheme.primary, SearchPillShape)
            } else {
                Modifier
            }
            val rowContent: @Composable () -> Unit = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SearchBarHeight)
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        // A text field cannot ellipsize, so an idle long query is drawn over it.
                        val showsSummary = !isFocused && currentText.isNotEmpty()
                        Box(modifier = Modifier.fillMaxWidth().alpha(if (showsSummary) 0f else 1f)) {
                            innerTextField()
                        }
                        if (currentText.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else if (showsSummary) {
                            Text(
                                text = currentText,
                                style = textStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                    if (currentText.isNotEmpty()) {
                        IconButton(
                            onClick = { fieldState.clear(onValueChange) },
                            modifier = Modifier
                                .size(40.dp)
                                .tvFocusable(shape = CircleShape, addFocusTarget = false),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        Spacer(Modifier.width(12.dp))
                    }
                }
            }
            if (pillContainer != null) {
                pillContainer(Modifier.fillMaxWidth().height(SearchBarHeight).then(focusBorder), rowContent)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SearchBarHeight)
                        .background(color, SearchPillShape)
                        .then(focusBorder),
                ) {
                    rowContent()
                }
            }
        },
    )
}
