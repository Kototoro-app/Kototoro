package org.skepsun.kototoro.reader.translate.domain

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** Gemini model names and the request options they need on Google's own endpoint. */
internal object GeminiModels {

    const val DEFAULT = "gemini-3.6-flash"

    private const val OFFICIAL_HOST = "generativelanguage.googleapis.com"
    private const val FLASH_LITE_REPLACEMENT = "gemini-3.1-flash-lite"

    // Shut down on 2026-06-01; replacements are Google's recommendations.
    // https://ai.google.dev/gemini-api/docs/deprecations
    private val retiredModels = mapOf(
        "gemini-2.0-flash" to DEFAULT,
        "gemini-2.0-flash-001" to DEFAULT,
        "gemini-2.0-flash-lite" to FLASH_LITE_REPLACEMENT,
        "gemini-2.0-flash-lite-001" to FLASH_LITE_REPLACEMENT,
    )

    private val modelInPath = Regex("(?<=/models/)[^/:?]+")

    /** Other hosts may still serve the old names, so only Google's own endpoint is matched. */
    fun isOfficialEndpoint(endpoint: String): Boolean =
        endpoint.trim().toHttpUrlOrNull()?.host == OFFICIAL_HOST

    fun replacementFor(model: String): String? = retiredModels[model.trim().removePrefix("models/")]

    /** Replaces a retired model named in a native `models/<name>:generateContent` address. */
    fun replaceRetiredModelInEndpoint(endpoint: String): String =
        if (isOfficialEndpoint(endpoint)) {
            modelInPath.replace(endpoint) { replacementFor(it.value) ?: it.value }
        } else {
            endpoint
        }

    /** Gemini 3 thinks at a medium level by default, which slows translation and uses up the output limit. */
    fun isThinkingModel(endpoint: String, model: String): Boolean =
        isOfficialEndpoint(endpoint) && model.trim().removePrefix("models/").startsWith("gemini-3")

    fun JSONObject.limitGeminiThinking(endpoint: String, model: String) {
        if (isThinkingModel(endpoint, model)) put("reasoning_effort", "low")
    }
}
