package org.skepsun.kototoro.details.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R

internal fun detailsAlternateTitles(displayTitle: String, originalTitle: String?, aliases: Collection<String>): List<String> =
    (listOfNotNull(originalTitle) + aliases).map(String::trim)
        .filter { it.isNotEmpty() && it != displayTitle.trim() }.distinct()

@Composable
internal fun DetailsAlternateTitlesRow(text: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(
            role = Role.Button, onClickLabel = stringResource(R.string.details_alternate_titles), onClick = onClick,
        ).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
            color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = color)
    }
}

@Composable
internal fun DetailsAlternateTitlesSheet(titles: List<String>, onCopy: (String) -> Unit, onDismissRequest: () -> Unit) {
    DetailsPlainBottomSheet(onDismissRequest = onDismissRequest) {
        Text(stringResource(R.string.details_alternate_titles), style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() })
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
            items(titles, key = { it }) { title ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp, horizontal = 4.dp)) {
                        SelectionContainer { Text(title, style = MaterialTheme.typography.bodyLarge) }
                    }
                    IconButton(onClick = { onCopy(title) }) {
                        Icon(painterResource(R.drawable.ic_copy), stringResource(R.string.details_copy_alternate_title, title))
                    }
                }
            }
        }
    }
}
