package org.skepsun.kototoro.reader.domain

data class TranslationLayerStateEvent(
    val pageId: Long,
    val state: TranslationLayerState,
    /**
     * True when this event reports a translated image that was just produced, so a page that is already on screen has
     * to be reloaded to show it. False for a report about a translation that already existed (a page found its cached
     * result while loading): the page is being loaded with that result anyway, and reloading it again only makes it
     * flash a second time.
     */
    val producedNewImage: Boolean = false,
)

/** Whether the reader has to rebuild the page the event is about. */
fun TranslationLayerStateEvent.needsPageReload(): Boolean =
    state == TranslationLayerState.READY && producedNewImage

enum class TranslationLayerState {
    IDLE,
    GENERATING,
    READY,
    FAILED,
}
