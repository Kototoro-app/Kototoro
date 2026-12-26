package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.extensions.SourceEmptyHintKind
import org.skepsun.kototoro.core.ui.compose.EmptyStatePanel
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.list.ui.model.EmptyHint

/**
 * Renders the reason the Explore source section is empty, with the next step for that reason.
 *
 * In Kototoro Pure, when no manga sources are enabled yet (not just hidden by filters), shows the
 * zero-onboarding 3-action card directly inside Browse so users can immediately add a JAR/Mihon
 * repo, import local manga, or restore a backup without blocking cold-start dialogs.
 */
@Composable
internal fun ExploreSourcesEmptyHint(
    hint: EmptyHint,
    onCreateShortcut: () -> Unit,
    onResetFilters: () -> Unit,
    onImportLocal: (() -> Unit)? = null,
    onRestoreBackup: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (LocalUiEditionPolicy.current.isPureEdition && hint.kind != SourceEmptyHintKind.HIDDEN_BY_FILTERS) {
        PureBrowseEmptyOnboardingCard(
            onAddSourceRepo = onCreateShortcut,
            onImportLocal = onImportLocal ?: onCreateShortcut,
            onRestoreBackup = onRestoreBackup ?: onCreateShortcut,
            modifier = modifier,
        )
        return
    }
    val (icon, onAction) = when (hint.kind) {
        SourceEmptyHintKind.HIDDEN_BY_FILTERS -> Icons.Outlined.SearchOff to onResetFilters
        else -> Icons.Outlined.Widgets to onCreateShortcut
    }
    EmptyStatePanel(
        icon = icon,
        title = stringResource(hint.textPrimary),
        message = stringResource(hint.textSecondary),
        actionLabel = hint.actionStringRes.takeIf { it != 0 }?.let { stringResource(it) },
        onAction = onAction,
        modifier = modifier,
    )
}

/**
 * Zero-onboarding 3-action card shown inside Pure Browse when no manga sources are configured yet.
 */
@Composable
internal fun PureBrowseEmptyOnboardingCard(
    onAddSourceRepo: () -> Unit,
    onImportLocal: () -> Unit,
    onRestoreBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.pure_browse_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.pure_browse_empty_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            PureOnboardingActionRow(
                icon = Icons.Outlined.CloudDownload,
                title = stringResource(R.string.pure_browse_action_add_repo),
                subtitle = stringResource(R.string.pure_browse_action_add_repo_desc),
                emphasized = true,
                onClick = onAddSourceRepo,
            )
            PureOnboardingActionRow(
                icon = Icons.Outlined.FolderOpen,
                title = stringResource(R.string.pure_browse_action_import_local),
                subtitle = stringResource(R.string.pure_browse_action_import_local_desc),
                emphasized = false,
                onClick = onImportLocal,
            )
            PureOnboardingActionRow(
                icon = Icons.Outlined.Restore,
                title = stringResource(R.string.pure_browse_action_restore_backup),
                subtitle = stringResource(R.string.pure_browse_action_restore_backup_desc),
                emphasized = false,
                onClick = onRestoreBackup,
            )
        }
    }
}

@Composable
private fun PureOnboardingActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (emphasized) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (emphasized) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.80f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                )
            }
        }
    }
}
