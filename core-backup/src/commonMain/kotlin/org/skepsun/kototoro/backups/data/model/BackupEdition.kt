package org.skepsun.kototoro.backups.data.model

/**
 * Which Kototoro wrote a backup. The two editions share the manga library and nothing else, so a backup of the other
 * edition may only be merged, never replace a library or bring its settings along.
 */
enum class BackupEdition {
    /** The full app on any platform. */
    FULL,

    /** Kototoro Pure, whose library holds manga only. */
    PURE,
    ;

    companion object {
        private const val APPLICATION_ID = "org.skepsun.kototoro"
        private const val PURE_APPLICATION_ID = "$APPLICATION_ID.pure"

        /** Null for backups no Kototoro wrote (Kotatsu and others) and for a missing index. */
        fun ofAppId(appId: String?): BackupEdition? = when {
            appId == null -> null
            appId == PURE_APPLICATION_ID || appId.startsWith("$PURE_APPLICATION_ID.") -> PURE
            appId == APPLICATION_ID || appId.startsWith("$APPLICATION_ID.") -> FULL
            else -> null
        }
    }
}
