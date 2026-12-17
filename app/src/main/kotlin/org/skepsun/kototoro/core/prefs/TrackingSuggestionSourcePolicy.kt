package org.skepsun.kototoro.core.prefs

enum class TrackingSuggestionSourcePolicy { DEFAULT, ENABLED, DISABLED }

internal fun trackingSuggestionSourcePolicy(
    key: String,
    excluded: Set<String>,
    included: Set<String>,
): TrackingSuggestionSourcePolicy = when (key) {
    in excluded -> TrackingSuggestionSourcePolicy.DISABLED
    in included -> TrackingSuggestionSourcePolicy.ENABLED
    else -> TrackingSuggestionSourcePolicy.DEFAULT
}

internal data class TrackingSuggestionSourcePolicies(
    val excluded: Map<String, String> = emptyMap(),
    val included: Set<String> = emptySet(),
) {
    fun withSources(sources: Map<String, String>, policy: TrackingSuggestionSourcePolicy) =
        TrackingSuggestionSourcePolicies(
            excluded = (excluded - sources.keys) + if (policy == TrackingSuggestionSourcePolicy.DISABLED) sources else emptyMap(),
            included = (included - sources.keys) + if (policy == TrackingSuggestionSourcePolicy.ENABLED) sources.keys else emptySet(),
        )
}
