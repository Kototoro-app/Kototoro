package org.skepsun.kototoro.migration.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.model.isUnresolved
import org.skepsun.kototoro.core.ui.compose.currentSourceOriginNames
import org.skepsun.kototoro.parsers.model.ContentSource

/**
 * Title for migration screens. An unresolved source would otherwise render as a
 * "loading…" placeholder, which hides which source actually disappeared. An uninstalled extension
 * keeps the name its backup gave it ([originNames], from `source_origins`) before falling back to
 * [unresolvedSourceLabel].
 */
fun ContentSource.migrationTitle(context: Context, originNames: Map<String, String> = emptyMap()): String =
    if (isUnresolved) originNames[name] ?: unresolvedSourceLabel(name) else getTitle(context)

/** [migrationTitle] with the `source_origins` names of the current composition. */
@Composable
@ReadOnlyComposable
fun ContentSource.migrationTitle(): String = migrationTitle(LocalContext.current, currentSourceOriginNames())

/**
 * A stored name such as `MIHON_7000000000000000001` is an ecosystem prefix and a numeric id. Shown
 * raw it reads as an internal error, so it becomes `Mihon …0001`: the ecosystem tells the user which
 * app the extension came from and the tail still tells two missing sources apart. Names that are not
 * of that shape (rule names, parser names) are already readable and stay as they are.
 */
internal fun unresolvedSourceLabel(name: String): String {
    val separator = name.indexOf('_')
    if (separator <= 0) return name
    val prefix = name.substring(0, separator)
    val id = name.substring(separator + 1)
    if (id.length < MIN_NUMERIC_ID_LENGTH || !id.all(Char::isDigit) || !prefix.all(Char::isLetter)) return name
    val ecosystem = prefix.lowercase().replaceFirstChar(Char::uppercaseChar)
    return "$ecosystem …${id.takeLast(VISIBLE_ID_DIGITS)}"
}

private const val MIN_NUMERIC_ID_LENGTH = 8
private const val VISIBLE_ID_DIGITS = 4
