package org.skepsun.kototoro.backups.domain

enum class BackupSection(
    val entryName: String,
) {

    INDEX("index"),
    HISTORY("history"),
    CATEGORIES("categories"),
    FAVOURITES("favourites"),
    SETTINGS("settings"),
    SETTINGS_READER_GRID("reader_grid"),
    BOOKMARKS("bookmarks"),
    SOURCES("sources"),
    SOURCE_ORIGINS("source_origins"),
    EXTENSION_REPOS("extension_repos"),
    EXTENSION_GROUPS("extension_groups"),
    SCROBBLING("scrobbling"),
    STATS("statistics"),
    SAVED_FILTERS("saved_filters"),
    AUTH("auth"),
    ENTITY_GRAPH_ENTITIES("entity_graph_entities"),
    ENTITY_GRAPH_BINDINGS("entity_graph_bindings"),
    ENTITY_GRAPH_RELATIONS("entity_graph_relations"),
    ENTITY_GRAPH_PREFS("entity_graph_prefs"),
    TRACKS("tracks"),
    TRACK_LOGS("track_logs"),
    // Entry name stays "projections" so older and newer backups remain compatible.
    CONTENTS("projections"),
    WORK_HISTORY("work_history"),
    WORK_FAVOURITES("work_favourites"),
    WORK_STATS("work_stats"),
    /** Optional Kototoro section; older readers ignore it without affecting other sections. */
    TRACKING_BINDINGS("tracking_bindings"),
    /** Translation glossaries of books; written only when there are some, ignored by older readers. */
    GLOSSARIES("glossaries"),
    ;

    companion object {

        fun of(entryName: String): BackupSection? {
            val name = entryName.lowercase()
            return entries.find { x -> x.entryName == name }
        }
    }
}
