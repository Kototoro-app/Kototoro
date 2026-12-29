package org.skepsun.kototoro.core.prefs

/** Who picked the reading mode stored for a title. The [id] is persisted, so it must not change. */
enum class ReaderModeOrigin(val id: Int) {

    AUTO(1),
    MANUAL(2),
    ;

    companion object {

        fun valueOf(id: Int?): ReaderModeOrigin? = entries.firstOrNull { it.id == id }
    }
}

/** The reading mode stored for a title; [origin] is null when it was stored before origins were recorded. */
data class ReaderModeSelection(
    val mode: ReaderMode,
    val origin: ReaderModeOrigin?,
)
