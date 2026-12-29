package org.skepsun.kototoro.sourcescore.domain

import kotlin.coroutines.CoroutineContext

/**
 * Marks a coroutine as doing something the reader asked for, the only work source statistics may count.
 *
 * Recording is denied by default: without this element nothing is measured. Background checks, source tests,
 * downloads and incognito sessions simply never add it, so an entry point somebody forgets loses a sample instead of
 * leaking one.
 *
 * A coroutine started in another scope does not inherit it; read it before handing the work over.
 *
 * It lives in core-source because [org.skepsun.kototoro.sourcescore.ProbingSourceRuntime] reads it and core-domain
 * already depends on this module.
 */
sealed interface ProbeOrigin : CoroutineContext.Element {

    override val key: CoroutineContext.Key<*> get() = Key

    data object User : ProbeOrigin

    companion object Key : CoroutineContext.Key<ProbeOrigin>
}
