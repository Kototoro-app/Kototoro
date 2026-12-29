package org.skepsun.kototoro.sourcescore.data

/**
 * The SQL that creates the source score tables, matching [SourceProbeEntity] and [SourceScoreEntity]. Kept apart from
 * the migration that runs it, so moving that migration to another version changes no SQL.
 */
internal object SourceScoreTables {

    private const val CREATE_PROBE = "CREATE TABLE IF NOT EXISTS `source_probe` (`day` INTEGER NOT NULL, " +
        "`source` TEXT NOT NULL, `medium` TEXT NOT NULL, `op` TEXT NOT NULL, `adult` INTEGER NOT NULL, " +
        "`ok` INTEGER NOT NULL, `fail` INTEGER NOT NULL, `empty` INTEGER NOT NULL, `challenge` INTEGER NOT NULL, " +
        "`latency_hist` TEXT NOT NULL, PRIMARY KEY(`day`, `source`, `medium`, `op`))"

    private const val CREATE_PROBE_SOURCE_INDEX =
        "CREATE INDEX IF NOT EXISTS `index_source_probe_source` ON `source_probe` (`source`)"

    private const val CREATE_SCORE = "CREATE TABLE IF NOT EXISTS `source_score` (`source` TEXT NOT NULL, " +
        "`medium` TEXT NOT NULL, `region` TEXT NOT NULL, `stability` REAL NOT NULL, `popularity` REAL NOT NULL, " +
        "`samples` REAL NOT NULL, `p50_ms` INTEGER, `challenge_rate` REAL NOT NULL, " +
        "`generated_at` INTEGER NOT NULL, PRIMARY KEY(`source`, `medium`))"

    val statements = listOf(CREATE_PROBE, CREATE_PROBE_SOURCE_INDEX, CREATE_SCORE)
}
