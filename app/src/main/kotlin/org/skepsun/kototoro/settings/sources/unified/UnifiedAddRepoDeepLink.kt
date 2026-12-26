package org.skepsun.kototoro.settings.sources.unified

import android.net.Uri
import org.skepsun.kototoro.core.edition.EditionProfile
import java.util.Locale

/**
 * Parsed payload for the `add-repo` deep link (`kototoro://add-repo?url=...&kind=...`).
 *
 * Historically only Mihon-compatible schemes were supported and the repository kind was
 * inferred from the URI scheme (`tachiyomi://`, `aniyomi://`, ...). The external repository
 * directory site (kototoro-repo-hub) needs one link format for every unified source kind,
 * so the `kind` query parameter is now authoritative when present, and the scheme only
 * acts as a fallback for legacy links.
 */
data class UnifiedAddRepoDeepLink(
    val kind: UnifiedSourceKind?,
    val url: String?,
) {
    companion object {
        val EMPTY = UnifiedAddRepoDeepLink(kind = null, url = null)
    }
}

sealed interface UnifiedAddRepoDeepLinkResolution {
    data object None : UnifiedAddRepoDeepLinkResolution
    data class Accepted(
        val kind: UnifiedSourceKind?,
        val url: String?,
    ) : UnifiedAddRepoDeepLinkResolution
    data class Rejected(
        val scheme: String?,
        val kind: UnifiedSourceKind?,
    ) : UnifiedAddRepoDeepLinkResolution
}

object UnifiedAddRepoDeepLinkParser {

    const val PARAM_KIND = "kind"
    const val PARAM_URL = "url"

    val PURE_ALLOWED_KINDS: Set<UnifiedSourceKind> = setOf(
        UnifiedSourceKind.JAR,
        UnifiedSourceKind.MIHON,
    )

    private val PURE_REJECTED_SCHEMES: Set<String> = setOf("aniyomi", "anikku")

    fun isKindAllowed(
        kind: UnifiedSourceKind,
        isPure: Boolean = EditionProfile.isPure,
    ): Boolean = !isPure || kind in PURE_ALLOWED_KINDS

    fun isSchemeRejected(
        scheme: String?,
        isPure: Boolean = EditionProfile.isPure,
    ): Boolean {
        if (!isPure) return false
        val normalized = scheme?.trim()?.lowercase(Locale.ROOT) ?: return false
        return normalized in PURE_REJECTED_SCHEMES
    }

    /**
     * Resolves an `add-repo` deep link (plus optional explicit extras) under edition rules.
     * In Pure edition, `aniyomi://`/`anikku://` schemes and any repository kind other than
     * [UnifiedSourceKind.JAR] or [UnifiedSourceKind.MIHON] are rejected.
     */
    fun resolve(
        uri: Uri?,
        extraKind: UnifiedSourceKind? = null,
        extraUrl: String? = null,
        isPure: Boolean = EditionProfile.isPure,
    ): UnifiedAddRepoDeepLinkResolution {
        val scheme = uri?.scheme?.trim()?.lowercase(Locale.ROOT)
        val parsed = fromUri(uri)
        val resolvedKind = extraKind ?: parsed.kind ?: kindFromScheme(scheme)
        val resolvedUrl = extraUrl?.trim()?.takeIf { it.isNotEmpty() } ?: parsed.url
        if (isSchemeRejected(scheme, isPure)) {
            return UnifiedAddRepoDeepLinkResolution.Rejected(
                scheme = scheme,
                kind = resolvedKind,
            )
        }
        if (resolvedKind != null && !isKindAllowed(resolvedKind, isPure)) {
            return UnifiedAddRepoDeepLinkResolution.Rejected(
                scheme = scheme,
                kind = resolvedKind,
            )
        }
        if (resolvedKind == null && resolvedUrl == null) {
            return UnifiedAddRepoDeepLinkResolution.None
        }
        return UnifiedAddRepoDeepLinkResolution.Accepted(
            kind = resolvedKind,
            url = resolvedUrl,
        )
    }

    /**
     * Parses `kind` and `url` query parameters from an `add-repo` deep-link [Uri].
     * A missing/blank parameter resolves to `null` (the caller decides how to fall back).
     */
    fun fromUri(uri: Uri?): UnifiedAddRepoDeepLink {
        if (uri == null) {
            return UnifiedAddRepoDeepLink.EMPTY
        }
        return UnifiedAddRepoDeepLink(
            kind = uri.getQueryParameter(PARAM_KIND).parseKind(),
            url = uri.getQueryParameter(PARAM_URL).normalizedUrl(),
        )
    }

    /**
     * Legacy scheme fallback: Mihon-style schemes map to [UnifiedSourceKind.MIHON],
     * Aniyomi/Anikku schemes map to [UnifiedSourceKind.ANIYOMI]. Anything else resolves
     * to `null` so callers can keep their existing behavior.
     */
    fun kindFromScheme(scheme: String?): UnifiedSourceKind? {
        return when (scheme?.trim()?.lowercase(Locale.ROOT)) {
            "aniyomi", "anikku" -> UnifiedSourceKind.ANIYOMI
            "tachiyomi" -> UnifiedSourceKind.MIHON
            else -> null
        }
    }

    private fun String?.parseKind(): UnifiedSourceKind? {
        if (isNullOrBlank()) {
            return null
        }
        val normalized = trim().lowercase(Locale.ROOT)
        return enumValues<UnifiedSourceKind>().firstOrNull { it.name.lowercase(Locale.ROOT) == normalized }
    }

    private fun String?.normalizedUrl(): String? {
        return this?.trim()?.takeIf { it.isNotEmpty() }
    }
}
