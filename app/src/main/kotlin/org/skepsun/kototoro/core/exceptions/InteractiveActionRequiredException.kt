package org.skepsun.kototoro.core.exceptions

import okio.IOException
import org.skepsun.kototoro.parsers.model.ContentSource

class InteractiveActionRequiredException(
    val source: ContentSource,
    val url: String,
    val userAgent: String? = null,
    val successCookieUrl: String? = null,
    val successCookieName: String? = null,
    /** Turns off AdBlock on the verification page, for challenges whose scripts it would block. */
    val bypassAdBlock: Boolean = false,
) : IOException("Interactive action is required for ${source.name}")
