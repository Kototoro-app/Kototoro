package org.skepsun.kototoro.reader.domain

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun resolveChapterBrowserUrl(
    publicUrl: String,
    contentUrl: String,
    chapterUrl: String?,
    sourceName: String,
    sourceChapterUrl: String? = null,
): String? {
    val publicPage = publicUrl.toBrowserUrl()
    val chapterPage = sourceChapterUrl?.toBrowserUrl() ?: chapterUrl?.let { url ->
        when {
            '|' !in url -> url.toBrowserUrl() ?: url.takeIf(String::isNotBlank)?.let { publicPage?.resolve(it) }
            sourceName == "COMICK" -> publicPage?.resolveComickChapter(url)
            else -> null
        }
    }
    return (chapterPage ?: publicPage ?: contentUrl.toBrowserUrl())?.toString()
}

private fun String.toBrowserUrl(): HttpUrl? = takeUnless { '|' in it }?.toHttpUrlOrNull()

private fun HttpUrl.resolveComickChapter(locator: String): HttpUrl? {
    // ComickParser stores slug|hid|type|number|language for page loading.
    val parts = locator.split('|', limit = 6)
    if (parts.size != 5 || parts.any { !it.matches(comickChapterField) || it == "." || it == ".." }) return null
    val (slug, hid, type, number, language) = parts
    val chapterPath = when (type) {
        "no" -> hid
        "chapter", "volume" -> "$hid-$type-$number-$language"
        else -> return null
    }
    return newBuilder()
        .encodedPath("/comic/")
        .addPathSegment(slug)
        .addPathSegment(chapterPath)
        .query(null)
        .fragment(null)
        .build()
}

private val comickChapterField = Regex("[A-Za-z0-9._~-]+")
