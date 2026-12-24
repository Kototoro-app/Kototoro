package org.skepsun.kototoro.reader.translate.domain

import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode

internal data class PendingRemoteTranslationConsent(
    val request: RemoteTranslationConsentRequest,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit = {},
)

internal fun AppSettings.evaluateRemoteTranslationConsent(
    isNovel: Boolean,
    customProviderLabel: String,
): RemoteTranslationConsentDecision = evaluateAndroidRemoteTranslationConsent(
    translationMode = readerTranslationMode,
    apiProviderPreset = readerTranslationApiProviderPreset,
    apiEndpoint = readerTranslationApiEndpoint,
    isNovel = isNovel,
    consentedEndpointKeys = remoteTranslationConsentedEndpoints,
    customProviderLabel = customProviderLabel,
)

internal fun AppSettings.isRemoteTranslationAllowed(isNovel: Boolean): Boolean =
    evaluateRemoteTranslationConsent(
        isNovel = isNovel,
        customProviderLabel = RemoteTranslationConsentPolicy.DEFAULT_PROVIDER_ID,
    ) is RemoteTranslationConsentDecision.Allowed

internal fun AppSettings.isRemoteTextApiAllowed(): Boolean =
    evaluateAndroidRemoteTranslationConsent(
        translationMode = readerTranslationMode,
        apiProviderPreset = readerTranslationApiProviderPreset,
        apiEndpoint = readerTranslationApiEndpoint,
        isNovel = false,
        consentedEndpointKeys = remoteTranslationConsentedEndpoints,
        customProviderLabel = RemoteTranslationConsentPolicy.DEFAULT_PROVIDER_ID,
    ) is RemoteTranslationConsentDecision.Allowed

internal fun AppSettings.evaluateRemoteAskBookConsent(
    customProviderLabel: String,
): RemoteTranslationConsentDecision = evaluateAndroidRemoteTranslationConsent(
    translationMode = ReaderTranslationMode.API_ONLY,
    apiProviderPreset = readerTranslationApiProviderPreset,
    apiEndpoint = readerTranslationApiEndpoint,
    isNovel = true,
    consentedEndpointKeys = remoteTranslationConsentedEndpoints,
    customProviderLabel = customProviderLabel,
)

internal fun AppSettings.isRemoteAskBookAllowed(): Boolean =
    evaluateRemoteAskBookConsent(
        customProviderLabel = RemoteTranslationConsentPolicy.DEFAULT_PROVIDER_ID,
    ) is RemoteTranslationConsentDecision.Allowed

internal fun evaluateAndroidRemoteTranslationConsent(
    translationMode: ReaderTranslationMode,
    apiProviderPreset: String,
    apiEndpoint: String,
    isNovel: Boolean,
    consentedEndpointKeys: Set<String>,
    customProviderLabel: String,
): RemoteTranslationConsentDecision {
    if (translationMode == ReaderTranslationMode.LOCAL_ONLY) {
        return RemoteTranslationConsentPolicy.evaluate(
            RemoteTranslationConsentInput(
                backend = RemoteTranslationBackend.LOCAL_OFFLINE,
                providerId = apiProviderPreset,
                providerDisplayName = customProviderLabel,
                endpointUrl = apiEndpoint,
                payloadKind = if (isNovel) {
                    RemoteTranslationPayloadKind.NOVEL_TEXT_AND_GLOSSARY
                } else {
                    RemoteTranslationPayloadKind.OCR_TEXT_AND_GLOSSARY
                },
                consentedEndpointKeys = consentedEndpointKeys,
            ),
        )
    }

    val normalizedPreset = RemoteTranslationConsentPolicy.normalizeProviderId(apiProviderPreset)
    val resolvedEndpoint = TranslationApiProviderCatalog.resolveChatEndpoint(
        providerId = normalizedPreset,
        customEndpoint = apiEndpoint,
    )
    val providerDisplayName = TranslationApiProviderCatalog.find(normalizedPreset)?.name
        ?: customProviderLabel.trim().ifBlank { normalizedPreset }
    val usageMode = when (translationMode) {
        ReaderTranslationMode.LOCAL_FIRST -> RemoteTranslationUsageMode.LOCAL_FIRST
        else -> RemoteTranslationUsageMode.API_ONLY
    }
    return RemoteTranslationConsentPolicy.evaluate(
        RemoteTranslationConsentInput(
            backend = RemoteTranslationBackend.REMOTE_TEXT_API,
            providerId = normalizedPreset,
            providerDisplayName = providerDisplayName,
            endpointUrl = resolvedEndpoint,
            payloadKind = if (isNovel) {
                RemoteTranslationPayloadKind.NOVEL_TEXT_AND_GLOSSARY
            } else {
                RemoteTranslationPayloadKind.OCR_TEXT_AND_GLOSSARY
            },
            consentedEndpointKeys = consentedEndpointKeys,
            usageMode = usageMode,
        ),
    )
}
