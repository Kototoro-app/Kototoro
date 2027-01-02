package org.skepsun.kototoro.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.core.content.edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.Proxy
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.browser.AdListUpdateWorker
import org.skepsun.kototoro.core.network.DoHProvider
import org.skepsun.kototoro.core.github.GitHubMirrorCatalogMeta
import org.skepsun.kototoro.core.github.GitHubMirrorSyncState
import org.skepsun.kototoro.core.github.latencyLabel
import org.skepsun.kototoro.core.github.mirrorProbeSummary
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.CloudflareStrategy
import org.skepsun.kototoro.core.prefs.GitHubMirrorEntry
import org.skepsun.kototoro.core.prefs.GitHubMirrorProbeState
import org.skepsun.kototoro.core.prefs.NetworkPolicy
import org.skepsun.kototoro.core.prefs.displayName
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.settings.compose.SettingsActionPreference
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.SettingsChoicePreference
import org.skepsun.kototoro.settings.compose.SettingsCollapsiblePreferenceGroup
import org.skepsun.kototoro.settings.compose.SettingsContentHorizontalPadding
import org.skepsun.kototoro.settings.compose.SettingsMaterialIcons
import org.skepsun.kototoro.settings.compose.settingsContentTopInset
import org.skepsun.kototoro.settings.compose.SettingsPreferenceGroup
import org.skepsun.kototoro.settings.compose.SettingsSliderPreference
import org.skepsun.kototoro.settings.compose.SettingsSwitchPreference
import org.skepsun.kototoro.settings.compose.SettingsTextInputPreference
import org.skepsun.kototoro.settings.compose.StorageAndNetworkSettingsScreen
import org.skepsun.kototoro.settings.support.CacheLimits
import org.skepsun.kototoro.settings.support.CacheLimitsTier
import org.skepsun.kototoro.settings.userdata.storage.StorageUsage

@Composable
fun StorageAndNetworkSettingsRoute(
    settings: AppSettings,
    viewModel: StorageAndNetworkSettingsViewModel,
    onOpenCacheLimits: () -> Unit,
    onOpenDataRemoval: () -> Unit,
    onOpenProxySettings: () -> Unit,
) {
    val context = LocalContext.current
    val storageUsage = viewModel.storageUsage.collectAsStateWithLifecycle().value

    val prefetchPolicy = settings.observeAsState(AppSettings.KEY_PREFETCH_CONTENT) { contentPrefetchPolicy }.value
    val pagesPreloadPolicy = settings.observeAsState(AppSettings.KEY_PAGES_PRELOAD) { pagesPreloadPolicy }.value
    val dnsOverHttps = settings.observeAsState(AppSettings.KEY_DOH) { dnsOverHttps }.value
    val cloudflareStrategy = settings.observeAsState(AppSettings.KEY_CLOUDFLARE_STRATEGY) {
        cloudflareStrategy
    }.value
    val dohCustomUrl = settings.observeAsState(AppSettings.KEY_DOH_CUSTOM_URL) { dohCustomUrl.orEmpty() }.value
    val dohCustomIps = settings.observeAsState(AppSettings.KEY_DOH_CUSTOM_IPS) { dohCustomIps.orEmpty() }.value
    val imagesProxy = settings.observeAsState(AppSettings.KEY_IMAGES_PROXY) { imagesProxy }.value
    val gitHubMirrorId = settings.observeAsState(AppSettings.KEY_GITHUB_MIRROR) { gitHubMirrorId }.value
    val huggingFaceMirror = settings.observeAsState(AppSettings.KEY_HUGGINGFACE_MIRROR) { huggingFaceMirror }.value
    val bangumiMirror = settings.observeAsState(AppSettings.KEY_BANGUMI_MIRROR) { bangumiMirror }.value
    val bangumiMirrorCustomBase = settings.observeAsState(AppSettings.KEY_BANGUMI_MIRROR_CUSTOM_BASE) {
        bangumiMirrorCustomBase.orEmpty()
    }.value
    val bangumiMirrorCustomApiBase = settings.observeAsState(AppSettings.KEY_BANGUMI_MIRROR_CUSTOM_API_BASE) {
        bangumiMirrorCustomApiBase.orEmpty()
    }.value
    val sslBypass = settings.observeAsState(AppSettings.KEY_SSL_BYPASS) { isSSLBypassEnabled }.value
    val offlineDisabled = settings.observeAsState(AppSettings.KEY_OFFLINE_DISABLED) { isOfflineCheckDisabled }.value
    val adBlock = settings.observeAsState(AppSettings.KEY_ADBLOCK) { isAdBlockEnabled }.value

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val dohLabels = context.resources.getStringArray(R.array.doh_providers)
    val imageProxyLabels = context.resources.getStringArray(R.array.image_proxies)
    val cloudflareStrategyLabels = context.resources.getStringArray(R.array.cloudflare_strategies)
    val cloudflareStrategyOptions = CloudflareStrategy.entries.mapIndexed { index, strategy ->
        SettingsChoiceOption(strategy, cloudflareStrategyLabels.getOrElse(index) { strategy.name })
    }

    val showRestartRequired: () -> Unit = {
        coroutineScope.launch {
            snackbarHostState.showSnackbar(
                message = context.getString(R.string.settings_apply_restart_required),
                duration = SnackbarDuration.Long,
            )
        }
    }

    LaunchedEffect(viewModel.onError, context, snackbarHostState) {
        viewModel.onError.collect { event ->
            event?.consume { error ->
                snackbarHostState.showSnackbar(error.getDisplayMessage(context.resources))
            }
        }
    }

    val githubMirrorSyncState = viewModel.mirrorSyncState.collectAsStateWithLifecycle().value
    val githubMirrorSyncMeta = viewModel.mirrorCatalogMeta.collectAsStateWithLifecycle().value
    val githubMirrorProbeState = viewModel.mirrorProbeState.collectAsStateWithLifecycle().value
    val githubMirrorProbeResults = viewModel.mirrorProbeResults.collectAsStateWithLifecycle().value
    val githubMirrorEntries = viewModel.mirrorEntries.collectAsStateWithLifecycle().value
    val githubMirrorSyncUrl = settings.observeAsState(AppSettings.KEY_GITHUB_MIRROR_SYNC_URL) {
        githubMirrorSyncUrl.orEmpty()
    }.value

    LaunchedEffect(githubMirrorSyncState) {
        when (val sync = githubMirrorSyncState) {
            is GitHubMirrorSyncState.Success -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.mirror_sync_success, sync.version, sync.mirrorCount),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            is GitHubMirrorSyncState.Failed -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.mirror_sync_failed, sync.error.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
            }
            // Nothing published for this branch is a known state, not an error:
            // reporting it as a failure made a working feature look broken.
            is GitHubMirrorSyncState.NoManifest -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.mirror_sync_no_manifest),
                    Toast.LENGTH_LONG,
                ).show()
            }
            else -> Unit
        }
    }

    val networkOptions = listOf(
        SettingsChoiceOption(NetworkPolicy.ALWAYS, context.getString(R.string.always)),
        SettingsChoiceOption(NetworkPolicy.NON_METERED, context.getString(R.string.only_using_wifi)),
        SettingsChoiceOption(NetworkPolicy.NEVER, context.getString(R.string.never)),
    )
    val dohOptions = listOf(
        SettingsChoiceOption(DoHProvider.NONE, dohLabels[0]),
        SettingsChoiceOption(DoHProvider.CUSTOM, dohLabels[1]),
        SettingsChoiceOption(DoHProvider.GOOGLE, dohLabels[2]),
        SettingsChoiceOption(DoHProvider.CLOUDFLARE, dohLabels[3]),
        SettingsChoiceOption(DoHProvider.ADGUARD, dohLabels[4]),
        SettingsChoiceOption(DoHProvider.ZERO_MS, dohLabels[5]),
    )
    val imageProxyOptions = listOf(
        SettingsChoiceOption(-1, imageProxyLabels[0]),
        SettingsChoiceOption(0, imageProxyLabels[1]),
        SettingsChoiceOption(1, imageProxyLabels[2]),
    )
    val gitHubMirrorOptions = githubMirrorEntries.map { entry ->
        SettingsChoiceOption(entry.id, entry.displayName(context) + githubMirrorProbeResults[entry.id].latencyLabel(context))
    }
    val huggingFaceMirrorOptions = listOf(
        SettingsChoiceOption(AppSettings.HuggingFaceMirror.NATIVE, "Direct Native (Default)"),
        SettingsChoiceOption(AppSettings.HuggingFaceMirror.HF_MIRROR, "hf-mirror.com"),
    )
    val bangumiMirrorOptions = listOf(
        SettingsChoiceOption(AppSettings.BangumiMirror.NATIVE, "Official (Default)"),
        SettingsChoiceOption(AppSettings.BangumiMirror.BANGUMI_LOL, "bangumi.pro"),
        SettingsChoiceOption(AppSettings.BangumiMirror.CUSTOM, "Custom"),
    )

    val cacheLimits = observeCacheLimits(settings)
    val cacheLimitsTier = CacheLimitsTier.of(cacheLimits)

    StorageAndNetworkSettingsScreen(
        storageTitle = context.getString(R.string.storage_usage),
        cacheLimitsTitle = context.getString(R.string.cache_limits),
        cacheLimits = {
            item {
                SettingsChoicePreference(
                    title = stringResource(R.string.cache_limits),
                    iconRes = R.drawable.ic_storage,
                    value = cacheLimitsTier,
                    options = CacheLimitsTier.entries
                        .filter { it.limits != null || it == cacheLimitsTier }
                        .map { SettingsChoiceOption(it, cacheLimitsTierLabel(it, cacheLimits)) },
                    summary = stringResource(R.string.cache_limit_applies_on_restart),
                    onSettingsClick = onOpenCacheLimits,
                    settingsIcon = SettingsMaterialIcons.Tune,
                    settingsContentDescription = stringResource(R.string.cache_limits_adjust),
                    onValueChange = { tier ->
                        tier.limits?.let {
                            it.saveTo(settings)
                            showRestartRequired()
                        }
                    },
                )
            }
        },
        dataRemovalTitle = context.getString(R.string.data_removal),
        networkTitle = context.getString(R.string.network),
        proxyMirrorsTitle = context.getString(R.string.network_group_proxy_mirrors),
        securityTitle = context.getString(R.string.network_group_security),
        storageUsage = storageUsage,
        snackbarHostState = snackbarHostState,
        onDataRemovalClick = onOpenDataRemoval,
        prefetchContent = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.prefetch_content),
                    iconRes = R.drawable.ic_download,
                    value = prefetchPolicy,
                    options = networkOptions,
                    onValueChange = { settings.contentPrefetchPolicy = it },
                )
            }
        },
        preloadPages = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.preload_pages),
                    iconRes = R.drawable.ic_book_page,
                    value = pagesPreloadPolicy,
                    options = networkOptions,
                    onValueChange = { settings.pagesPreloadPolicy = it },
                )
            }
        },
        proxy = {
            item {
                SettingsActionPreference(
                    title = context.getString(R.string.proxy),
                    iconRes = R.drawable.ic_web,
                    summary = buildProxySummary(settings, context),
                    onClick = onOpenProxySettings,
                )
            }
        },
        dns = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.dns_over_https),
                    iconRes = R.drawable.ic_dns,
                    value = dnsOverHttps,
                    options = dohOptions,
                    onValueChange = { settings.dnsOverHttps = it },
                )
            }
        },
        customDohUrl = {
            if (dnsOverHttps == DoHProvider.CUSTOM) {
                item {
                    SettingsTextInputPreference(
                        title = context.getString(R.string.pref_doh_custom_url),
                        iconRes = R.drawable.ic_web,
                        value = dohCustomUrl,
                        onValueChange = { settings.dohCustomUrl = it },
                    )
                }
            }
        },
        customDohIps = {
            if (dnsOverHttps == DoHProvider.CUSTOM) {
                item {
                    SettingsTextInputPreference(
                        title = context.getString(R.string.pref_doh_custom_ips),
                        iconRes = R.drawable.ic_dns,
                        value = dohCustomIps,
                        onValueChange = { settings.dohCustomIps = it },
                    )
                }
            }
        },
        webViewTransport = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.pref_cloudflare_strategy),
                    iconRes = R.drawable.ic_web,
                    value = cloudflareStrategy,
                    options = cloudflareStrategyOptions,
                    summary = context.getString(R.string.pref_cloudflare_strategy_summary),
                    onValueChange = { settings.cloudflareStrategy = it },
                )
            }
        },
        imageProxy = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.images_proxy_title),
                    iconRes = R.drawable.ic_images,
                    value = imagesProxy,
                    options = imageProxyOptions,
                    onValueChange = { settings.imagesProxy = it },
                )
            }
        },
        githubMirror = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.pref_github_mirror),
                    iconRes = R.drawable.ic_code,
                    value = gitHubMirrorId,
                    options = gitHubMirrorOptions,
                    summary = context.getString(R.string.pref_github_mirror_summary),
                    onValueChange = { settings.gitHubMirrorId = it },
                )
            }
            item {
                val syncing = githubMirrorSyncState is GitHubMirrorSyncState.Refreshing
                SettingsActionPreference(
                    title = context.getString(
                        if (syncing) R.string.mirror_sync_cancel else R.string.mirror_sync_term,
                    ),
                    summary = mirrorSyncSummary(context, githubMirrorSyncState, githubMirrorSyncMeta),
                    iconRes = R.drawable.ic_sync,
                    enabled = true,
                    showChevron = false,
                    onClick = {
                        if (syncing) {
                            viewModel.cancelMirrorCatalogSync()
                        } else {
                            viewModel.refreshMirrorCatalog()
                        }
                    },
                )
            }
            item {
                val probing = githubMirrorProbeState is GitHubMirrorProbeState.Running
                SettingsActionPreference(
                    title = context.getString(
                        if (probing) R.string.mirror_probe_cancel else R.string.mirror_probe_action,
                    ),
                    summary = mirrorProbeSummary(context, githubMirrorProbeState, githubMirrorEntries),
                    iconRes = R.drawable.ic_wifi,
                    enabled = true,
                    showChevron = false,
                    onClick = {
                        if (probing) {
                            viewModel.cancelMirrorProbes()
                        } else {
                            viewModel.probeMirrors()
                        }
                    },
                )
            }
            item {
                SettingsTextInputPreference(
                    title = context.getString(R.string.mirror_sync_url_title),
                    value = githubMirrorSyncUrl,
                    summary = context.getString(R.string.mirror_sync_url_summary),
                    placeholder = context.getString(R.string.mirror_sync_url_default, mirrorSyncDefaultUrl(context)),
                    iconRes = R.drawable.ic_edit,
                    onValueChange = { settings.githubMirrorSyncUrl = it },
                )
            }
        },
        huggingFaceMirror = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.pref_huggingface_mirror),
                    iconRes = R.drawable.ic_face,
                    value = huggingFaceMirror,
                    options = huggingFaceMirrorOptions,
                    summary = context.getString(R.string.pref_huggingface_mirror_summary),
                    onValueChange = { settings.huggingFaceMirror = it },
                )
            }
        },
        bangumiMirror = {
            item {
                SettingsChoicePreference(
                    title = context.getString(R.string.pref_bangumi_mirror),
                    iconRes = R.drawable.ic_content_video,
                    value = bangumiMirror,
                    options = bangumiMirrorOptions,
                    summary = context.getString(R.string.pref_bangumi_mirror_summary),
                    onValueChange = { settings.bangumiMirror = it },
                )
            }
        },
        bangumiMirrorCustomBase = {
            if (bangumiMirror == AppSettings.BangumiMirror.CUSTOM) {
                item {
                    SettingsTextInputPreference(
                        title = context.getString(R.string.pref_bangumi_mirror_custom_base),
                        iconRes = R.drawable.ic_web,
                        value = bangumiMirrorCustomBase,
                        summary = context.getString(R.string.pref_bangumi_mirror_custom_base_summary),
                        placeholder = "https://bangumi.pro",
                        onValueChange = { settings.bangumiMirrorCustomBase = it },
                    )
                }
                item {
                    SettingsTextInputPreference(
                        title = context.getString(R.string.pref_bangumi_mirror_custom_api_base),
                        iconRes = R.drawable.ic_dns,
                        value = bangumiMirrorCustomApiBase,
                        summary = context.getString(R.string.pref_bangumi_mirror_custom_api_base_summary),
                        placeholder = "https://api.bangumi.pro",
                        onValueChange = { settings.bangumiMirrorCustomApiBase = it },
                    )
                }
            }
        },
        sslBypass = {
            item {
                SettingsSwitchPreference(
                    title = context.getString(R.string.ignore_ssl_errors),
                    iconRes = R.drawable.ic_lock_open,
                    checked = sslBypass,
                    summary = context.getString(R.string.ignore_ssl_errors_summary),
                    onCheckedChange = {
                        settings.isSSLBypassEnabled = it
                        if (it) {
                            showRestartRequired()
                        }
                    },
                )
            }
        },
        offlineCheck = {
            item {
                SettingsSwitchPreference(
                    title = context.getString(R.string.disable_connectivity_check),
                    iconRes = R.drawable.ic_offline,
                    checked = offlineDisabled,
                    summary = context.getString(R.string.disable_connectivity_check_summary),
                    onCheckedChange = { settings.isOfflineCheckDisabled = it },
                )
            }
        },
        adBlock = {
            item {
                SettingsSwitchPreference(
                    title = context.getString(R.string.adblock),
                    iconRes = R.drawable.ic_disable,
                    checked = adBlock,
                    summary = context.getString(R.string.adblock_summary),
                    onCheckedChange = { enabled ->
                        settings.isAdBlockEnabled = enabled
                        if (enabled) {
                            coroutineScope.launch(Dispatchers.Default) {
                                AdListUpdateWorker.enqueue(context)
                            }
                        }
                    },
                )
            }
        },
    )
}

internal fun formatCacheLimitMb(mb: Int): String = when {
    mb >= 1024 && mb % 1024 == 0 -> "${mb / 1024} GB"
    mb >= 1024 -> String.format(Locale.getDefault(), "%.1f GB", mb / 1024f)
    else -> "$mb MB"
}

/** The name of a tier with the size it adds up to, such as "Balanced · 7.5 GB". */
@Composable
private fun cacheLimitsTierLabel(tier: CacheLimitsTier, current: CacheLimits): String {
    val limits = tier.limits ?: current
    val total = formatCacheLimitMb(limits.total)
    val unlimited = stringResource(R.string.reader_super_resolution_cache_limit_unlimited)
    return "${stringResource(tier.titleRes)} · " + if (limits.isUnlimited) "$total + $unlimited" else total
}

@Composable
private fun observeCacheLimits(settings: AppSettings) = CacheLimits(
    thumbnails = settings.observeAsState(AppSettings.KEY_THUMBS_CACHE_MB) { thumbsCacheSizeMb }.value,
    chapterThumbnails = settings.observeAsState(AppSettings.KEY_CHAPTER_THUMBS_CACHE_MB) {
        chapterThumbsCacheSizeMb
    }.value,
    favicons = settings.observeAsState(AppSettings.KEY_FAVICON_CACHE_MB) { faviconCacheSizeMb }.value,
    pages = settings.observeAsState(AppSettings.KEY_PAGES_CACHE_MB) { pagesCacheSizeMb }.value,
    novels = settings.observeAsState(AppSettings.KEY_NOVEL_CACHE_MB) { novelCacheSizeMb }.value,
    speech = settings.observeAsState(AppSettings.KEY_TTS_CACHE_MB) { ttsCacheSizeMb }.value,
    upscaledPages = settings.observeAsState(AppSettings.KEY_READER_SUPER_RESOLUTION_CACHE_LIMIT) {
        readerSuperResolutionCacheLimitMb
    }.value,
    video = settings.observeAsState(AppSettings.KEY_VIDEO_CACHE_MB) { videoCacheSizeMb }.value,
    videoProxy = settings.observeAsState(AppSettings.KEY_VIDEO_PROXY_CACHE_MB) { videoProxyCacheSizeMb }.value,
    torrent = settings.observeAsState(AppSettings.KEY_TORRENT_CACHE_MB) { torrentCacheSizeMb }.value,
    danmaku = settings.observeAsState(AppSettings.KEY_VIDEO_DANMAKU_CACHE_MB) { videoDanmakuCacheSizeMb }.value,
    network = settings.observeAsState(AppSettings.KEY_HTTP_CACHE_MB_LIMIT) { httpCacheSizeMb }.value,
)

/** One slider for two caches nobody tells apart; [other] differs only where the two were set one by one before. */
@Composable
private fun SharedCacheLimitPreference(
    title: String,
    iconRes: Int,
    value: Int,
    other: Int,
    valueRange: IntRange,
    step: Int,
    onValueChange: (Int) -> Unit,
) = SettingsSliderPreference(
    title = title,
    iconRes = iconRes,
    value = value,
    valueRange = valueRange,
    step = step,
    summary = if (value == other) {
        stringResource(R.string.cache_limit_each)
    } else {
        stringResource(R.string.cache_limit_pair_differs, formatCacheLimitMb(value), formatCacheLimitMb(other))
    },
    valueText = ::formatCacheLimitMb,
    onValueChange = onValueChange,
)

/** The limits one by one, for those who want more than the tiers of the storage page. */
@Composable
fun CacheLimitsSettingsRoute(
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val limits = observeCacheLimits(settings)
    val upscaledLimitLabels = context.resources.getStringArray(R.array.reader_super_resolution_cache_limits)
    val upscaledLimitValues = context.resources.getStringArray(R.array.values_reader_super_resolution_cache_limits)
    val showRestartRequired = {
        Toast.makeText(context, R.string.settings_apply_restart_required, Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = settingsContentTopInset())
            .padding(horizontal = SettingsContentHorizontalPadding, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = cacheLimitsTierLabel(CacheLimitsTier.of(limits), limits) + "\n" +
                stringResource(R.string.cache_limit_applies_on_restart),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        SettingsPreferenceGroup(title = "") {
            item("pages_cache_mb") {
                SettingsSliderPreference(
                    title = stringResource(R.string.pages_cache_limit),
                    iconRes = R.drawable.ic_book_page,
                    value = limits.pages,
                    valueRange = 64..4096,
                    step = 64,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = {
                        settings.pagesCacheSizeMb = it
                        showRestartRequired()
                    },
                )
            }
            item("thumbs_cache_mb") {
                SettingsSliderPreference(
                    title = stringResource(R.string.thumbnails_cache_limit),
                    iconRes = R.drawable.ic_images,
                    value = limits.thumbnails,
                    valueRange = 32..2048,
                    step = 32,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = {
                        settings.thumbsCacheSizeMb = it
                        showRestartRequired()
                    },
                )
            }
            item("novel_cache_mb") {
                SharedCacheLimitPreference(
                    title = stringResource(R.string.novel_and_speech_cache_limit),
                    iconRes = R.drawable.ic_read,
                    value = limits.novels,
                    other = limits.speech,
                    valueRange = 32..2048,
                    step = 32,
                    onValueChange = {
                        settings.novelCacheSizeMb = it
                        settings.ttsCacheSizeMb = it
                        showRestartRequired()
                    },
                )
            }
            item("reader_super_resolution_cache_limit") {
                SettingsChoicePreference(
                    title = stringResource(R.string.reader_super_resolution_cache_limit),
                    iconRes = R.drawable.ic_zoom_in,
                    value = limits.upscaledPages.toString(),
                    options = upscaledLimitLabels.mapIndexed { index, label ->
                        SettingsChoiceOption(upscaledLimitValues[index], label)
                    },
                    onValueChange = {
                        settings.prefs.edit { putString(AppSettings.KEY_READER_SUPER_RESOLUTION_CACHE_LIMIT, it) }
                    },
                )
            }
            item("video_cache_mb") {
                SharedCacheLimitPreference(
                    title = stringResource(R.string.video_cache_limit),
                    iconRes = R.drawable.ic_content_video,
                    value = limits.video,
                    other = limits.videoProxy,
                    valueRange = 256..4096,
                    step = 128,
                    onValueChange = {
                        settings.videoCacheSizeMb = it
                        settings.videoProxyCacheSizeMb = it
                    },
                )
            }
            item("torrent_cache_mb") {
                SettingsSliderPreference(
                    title = stringResource(R.string.torrent_cache_limit),
                    iconRes = R.drawable.ic_network_cellular,
                    value = limits.torrent,
                    valueRange = 512..16384,
                    step = 512,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = { settings.torrentCacheSizeMb = it },
                )
            }
        }
        if (org.skepsun.kototoro.reader.domain.prepared.preparedSrManagementAvailable) {
            SettingsPreferenceGroup(title = stringResource(R.string.prepared_sr_offline)) {
                item { org.skepsun.kototoro.reader.domain.prepared.PreparedSrStorageControls() }
            }
        }
        SettingsCollapsiblePreferenceGroup(title = stringResource(R.string.cache_limits_small)) {
            item("chapter_thumbs_cache_mb") {
                SettingsSliderPreference(
                    title = stringResource(R.string.chapter_thumbnails_cache_limit),
                    iconRes = R.drawable.ic_images,
                    value = limits.chapterThumbnails,
                    valueRange = 16..1024,
                    step = 16,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = {
                        settings.chapterThumbsCacheSizeMb = it
                        showRestartRequired()
                    },
                )
            }
            item("favicon_cache_mb") {
                SettingsSliderPreference(
                    title = stringResource(R.string.favicons_cache_limit),
                    iconRes = R.drawable.ic_web,
                    value = limits.favicons,
                    valueRange = 4..128,
                    step = 4,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = {
                        settings.faviconCacheSizeMb = it
                        showRestartRequired()
                    },
                )
            }
            item("video_danmaku_cache_mb") {
                SettingsSliderPreference(
                    title = stringResource(R.string.danmaku_cache_limit),
                    iconRes = R.drawable.ic_danmaku,
                    value = limits.danmaku,
                    valueRange = 16..1024,
                    step = 16,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = { settings.videoDanmakuCacheSizeMb = it },
                )
            }
            item("http_cache_mb_limit") {
                SettingsSliderPreference(
                    title = stringResource(R.string.network_cache_limit),
                    iconRes = R.drawable.ic_web,
                    value = limits.network,
                    valueRange = 32..2048,
                    step = 32,
                    valueText = ::formatCacheLimitMb,
                    onValueChange = {
                        settings.httpCacheSizeMb = it
                        showRestartRequired()
                    },
                )
            }
        }
    }
}

private fun buildProxySummary(
    settings: AppSettings,
    context: android.content.Context,
): String {
    val type = settings.proxyType
    val address = settings.proxyAddress
    val port = settings.proxyPort
    return when {
        type == Proxy.Type.DIRECT -> context.getString(R.string.disabled)
        address.isNullOrEmpty() || port == 0 -> context.getString(R.string.invalid_proxy_configuration)
        else -> "$address:$port"
    }
}

private fun mirrorSyncDefaultUrl(context: android.content.Context): String {
    val repo = context.getString(R.string.github_updates_repo)
    return "https://cdn.jsdmirror.com/gh/$repo@main/docs/github-mirrors.json"
}

private fun mirrorSyncSummary(
    context: android.content.Context,
    state: GitHubMirrorSyncState,
    meta: GitHubMirrorCatalogMeta,
): String = when (state) {
    is GitHubMirrorSyncState.Refreshing -> context.getString(R.string.mirror_sync_in_progress)
    is GitHubMirrorSyncState.Success -> context.getString(R.string.mirror_sync_success, state.version, state.mirrorCount)
    is GitHubMirrorSyncState.Failed -> context.getString(R.string.mirror_sync_failed_summary)
    is GitHubMirrorSyncState.NoManifest -> context.getString(R.string.mirror_sync_no_manifest_summary)
    GitHubMirrorSyncState.Idle -> {
        if (meta.lastRefreshAt > 0L) {
            context.getString(R.string.mirror_sync_last_updated, meta.version.orEmpty())
        } else {
            context.getString(R.string.mirror_sync_never)
        }
    }
}

