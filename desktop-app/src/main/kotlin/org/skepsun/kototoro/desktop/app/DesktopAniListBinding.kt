package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.tracking.domain.trackingDisplayTitle
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.library.SourceTracking
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata

private val aniListCatalogUrl = Regex("""https://anilist\.co/(manga|anime)/([1-9][0-9]{0,9})(?:/[A-Za-z0-9_-]*)?/?(?:[?#][^\s]*)?""")

/** Only extract the catalog ID; never send a request to the pasted URL. */
internal fun desktopAniListCatalogId(input: String, episodes: Boolean = false): Long? =
    aniListCatalogUrl.matchEntire(input.trim())?.groupValues
        ?.takeIf { it[1] == if (episodes) "anime" else "manga" }?.get(2)?.toLongOrNull()
        ?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }

private val malCatalogUrl = Regex("""https://(?:www\.)?myanimelist\.net/(manga|anime)/([1-9][0-9]{0,9})(?:/[A-Za-z0-9_.%~-]*)?/?(?:[?#][^\s]*)?""")

internal fun desktopMalCatalogId(input: String, episodes: Boolean): Long? =
    malCatalogUrl.matchEntire(input.trim())?.groupValues
        ?.takeIf { it[1] == if (episodes) "anime" else "manga" }?.get(2)?.toLongOrNull()
        ?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }

private val kitsuCatalogUrl = Regex("""https://kitsu\.(?:app|io)/(manga|anime)/([A-Za-z0-9_-]{1,160})/?(?:[?#][^\s]*)?""")

internal fun desktopKitsuCatalogKey(input: String, episodes: Boolean): String? =
    kitsuCatalogUrl.matchEntire(input.trim())?.groupValues
        ?.takeIf { it[1] == if (episodes) "anime" else "manga" }?.get(2)

private val shikimoriCatalogUrl = Regex("""https://shikimori\.(?:io|one)/(mangas|ranobe|animes)/([1-9][0-9]{0,9})(?:-[A-Za-z0-9_%~-]*)?/?(?:[?#][^\s]*)?""")

internal fun desktopShikimoriCatalogId(input: String, kind: String): Long? =
    shikimoriCatalogUrl.matchEntire(input.trim())?.groupValues
        ?.takeIf { it[1] == when (kind) { "VIDEO" -> "animes"; "NOVEL" -> "ranobe"; else -> "mangas" } }
        ?.get(2)?.toLongOrNull()?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }

private val bangumiCatalogUrl = Regex("""https://(?:bgm\.tv|bangumi\.tv|chii\.in)/subject/([1-9][0-9]{0,9})/?(?:[?#][^\s]*)?""")

internal fun desktopBangumiCatalogId(input: String, kind: String): Long? =
    bangumiCatalogUrl.matchEntire(input.trim())?.groupValues?.get(1)
        ?.toLongOrNull()?.takeIf { kind == "VIDEO" && it in 1L..Int.MAX_VALUE.toLong() }

@Composable
internal fun DesktopAniListBinding(controller: DesktopController, content: SourceContent, account: DesktopAniListAccount = controller.aniListAccount) {
    key(content.id, content.source.name, content.url, account.site) {
        val database = controller.session.storage.database
        val dao = database.getTrackingSiteDao()
        val service = account.site.id
        val scope = rememberCoroutineScope()
        var linked by remember { mutableStateOf<Boolean?>(null) }
        var open by remember { mutableStateOf(false) }
        var input by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var errorKey by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf<TrackingMetadata?>(null) }
        LaunchedEffect(database) {
            linked = dao.findLinksByManga(service, content.id).isNotEmpty()
        }
        if (linked == false) {
            OutlinedButton(
                onClick = { open = true },
                modifier = Modifier.testTag("details-anilist-link"),
            ) { Text(account.text("tracker.link.open")) }
        } else if (linked == true) {
            Text(account.text("tracker.link.linked"), style = MaterialTheme.typography.bodySmall)
        }
        fun dismiss() {
            if (busy) return
            open = false
            input = ""
            errorKey = null
            preview = null
        }
        if (open) {
            val candidate = preview
            AlertDialog(
                onDismissRequest = { dismiss() },
                title = { Text(account.text(if (candidate == null) "tracker.link.open" else "tracker.link.confirm")) },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (candidate == null) {
                        Text(account.text(if (content.source.contentType == "VIDEO") "tracker.link.animeExplain" else "tracker.link.explain"))
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it.take(512); errorKey = null },
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(account.text("tracker.link.url")) },
                        )
                    } else {
                        val language by controller.trackerProgressSettings.titleLanguage.collectAsState()
                        Text(trackingDisplayTitle(candidate.title, candidate.titleVariants, language.key, java.util.Locale.getDefault().toLanguageTag()), style = MaterialTheme.typography.titleMedium)
                        Text(account.text("tracker.link.target", content.title, candidate.remoteId))
                        Text(account.text("tracker.link.localOnly"))
                    }
                    errorKey?.let { Text(account.text(it), color = MaterialTheme.colorScheme.error) }
                } },
                confirmButton = {
                    TextButton(
                        onClick = {
                            busy = true
                            errorKey = null
                            val submitted = input
                            scope.launch {
                                var done = false
                                try {
                                    if (candidate == null) {
                                        preview = account.previewLink(submitted, content.source.contentType)
                                    } else if (SourceTracking(database).bindIfUnbound(content, candidate.desktopLinkEntity())) {
                                        linked = true
                                        done = true
                                    } else {
                                        linked = true
                                        errorKey = "tracker.link.already"
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    errorKey = if (candidate == null) "tracker.link.lookupFailed" else "tracker.link.saveFailed"
                                } finally {
                                    busy = false
                                }
                                if (done) dismiss()
                            }
                        },
                        enabled = !busy && linked == false && (candidate != null || account.acceptsCatalogUrl(input, content.source.contentType)),
                    ) { Text(account.text(when {
                        busy -> "tracker.progress.busy"
                        candidate == null -> "tracker.link.preview"
                        else -> "tracker.link.apply"
                    })) }
                },
                dismissButton = { TextButton({ dismiss() }, enabled = !busy) { Text(account.text("common.cancel")) } },
            )
        }
    }
}

private fun TrackingMetadata.desktopLinkEntity(): TrackingSiteItemEntity {
    val now = System.currentTimeMillis()
    return TrackingSiteItemEntity(
        service = service, remoteId = remoteId, title = title, altTitles = null,
        titleVariantsJson = org.skepsun.kototoro.tracking.domain.encodeTrackerTitles(titleVariants),
        primaryTitle = null, secondaryTitle = null, rating = score, scoreMax = scoreMax,
        rank = null, summary = null, progressText = null, updatedAtText = null, tags = null,
        year = year, authors = null, coverUrl = coverUrl, totalEpisodes = totalChapters,
        publishDate = releaseDate, siteUrl = url, cachedAt = now, updatedAt = now,
    )
}
