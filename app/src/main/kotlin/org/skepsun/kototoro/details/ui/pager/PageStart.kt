package org.skepsun.kototoro.details.ui.pager

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/**
 * Holds back the work that a page starts while it is being created, until [open] is called.
 *
 * A title page starts some thirty flows and several loads at once. Without this they fill the fast cores just while the
 * main thread builds the first frame of the page, which then takes about twice as long.
 */
class PageStart {
    private val lock = Any()

    @Volatile
    private var held: MutableList<Runnable>? = ArrayList()

    /** Hands over everything that was held back. From here on the dispatchers behave like their targets. */
    fun open() {
        val blocks = synchronized(lock) { held.also { held = null } } ?: return
        blocks.forEach(Runnable::run)
    }

    /** [target] behind this start. */
    fun behind(target: CoroutineDispatcher): CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (held != null) {
                synchronized(lock) {
                    held?.let {
                        it += Runnable { target.dispatch(context, block) }
                        return
                    }
                }
            }
            target.dispatch(context, block)
        }

        override fun toString() = "PageStart($target)"
    }
}
