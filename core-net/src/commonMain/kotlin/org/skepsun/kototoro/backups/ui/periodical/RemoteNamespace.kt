package org.skepsun.kototoro.backups.ui.periodical

/** Who wrote a remote backup, as its file name says; retention never crosses from one namespace into another. */
enum class RemoteNamespace(val writerGeneration: Int) {
    V1(1),
    V2(2),
    V3(3),

    /** Kototoro Pure: the same archive as [V3], but holding a manga-only library. */
    PURE(3),
}
