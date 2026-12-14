package org.skepsun.kototoro.download.ui.worker

import org.jsoup.Jsoup
import java.io.IOException

/** The chapter will be saved as HTML. Empty markup alone is not a downloadable page. */
internal fun hasNovelDownloadPayload(html: String, imageUrls: List<String>): Boolean {
    if (Jsoup.parseBodyFragment(html).body().text().any {
            !it.isWhitespace() && !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt()
        }
    ) {
        return true
    }
    return imageUrls.any { url ->
        when {
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true) ->
                url.substringAfter("://").substringBefore('/').isNotBlank()
            url.startsWith("data:image/", ignoreCase = true) ->
                url.substringAfter(',', "").isNotBlank()
            else -> false
        }
    }
}


/** A missing response can be transient. An actually received empty chapter is not a network failure. */
internal fun noReadableNovelChapterError(hasMissingPayload: Boolean): Throwable =
    if (hasMissingPayload) {
        IOException("No readable novel chapters were downloaded")
    } else {
        IllegalStateException("No readable novel chapters were downloaded")
    }
