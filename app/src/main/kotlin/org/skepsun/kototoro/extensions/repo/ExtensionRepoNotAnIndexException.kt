package org.skepsun.kototoro.extensions.repo

import java.io.IOException

/**
 * The address given as an extension repository answers with a web page (`text/html`) instead of an index, which is
 * what a project's website looks like. The real index is usually linked from that site or its `repo.json`.
 */
class ExtensionRepoNotAnIndexException(
    val url: String,
    val contentType: String?,
) : IOException("Repository address serves a web page, not an index: $url ($contentType)")
