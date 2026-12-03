package org.skepsun.kototoro.history.data

// Use the reading branch when known. The furthest position is kept while re-reading earlier chapters.
internal const val UNREAD_CHAPTER_POSITION_JOINS = """
    LEFT JOIN chapters current_chapter ON current_chapter.manga_id = wh.manga_id
        AND current_chapter.chapter_id = COALESCE(wh.parent_chapter_id, wh.chapter_id)
    LEFT JOIN chapters furthest_chapter ON furthest_chapter.manga_id = wh.manga_id
        AND furthest_chapter.chapter_id = wh.furthest_chapter_id
        AND (current_chapter.chapter_id IS NULL OR furthest_chapter.branch IS current_chapter.branch)
"""

// Same number/volume order as chapterIsAfter, for a chapter `c` against the joined position row.
private const val IS_AFTER_CURRENT = """(CASE
    WHEN c.volume > 0 AND current_chapter.volume > 0 AND c.volume != current_chapter.volume
    THEN c.volume > current_chapter.volume ELSE c.number > current_chapter.number END)"""

private const val IS_AFTER_FURTHEST = """(CASE
    WHEN c.volume > 0 AND furthest_chapter.volume > 0 AND c.volume != furthest_chapter.volume
    THEN c.volume > furthest_chapter.volume ELSE c.number > furthest_chapter.number END)"""

private const val FURTHEST_IS_AFTER_CURRENT = """(CASE
    WHEN furthest_chapter.volume > 0 AND current_chapter.volume > 0
        AND furthest_chapter.volume != current_chapter.volume
    THEN furthest_chapter.volume > current_chapter.volume
    ELSE furthest_chapter.number > current_chapter.number END)"""

private const val CURRENT_BRANCH_CHAPTERS =
    "(SELECT COUNT(*) FROM chapters c WHERE c.manga_id = wh.manga_id AND c.branch IS current_chapter.branch)"

private const val CHAPTERS_AFTER_CURRENT = """(SELECT COUNT(*) FROM chapters c
    WHERE c.manga_id = wh.manga_id AND c.branch IS current_chapter.branch AND $IS_AFTER_CURRENT)"""

private const val CHAPTERS_AFTER_FURTHEST = """(SELECT COUNT(*) FROM chapters c
    WHERE c.manga_id = wh.manga_id AND c.branch IS furthest_chapter.branch AND $IS_AFTER_FURTHEST)"""

// Chapters left to read: those after the reading position, plus the chapter being read until its last page is reached
// (the end-of-chapter test the update tracker uses). Once the reader went back to an earlier chapter, the furthest
// one is only known to have been opened, not finished, so it stays unread. A missing position falls back to saved
// progress in the domain.
internal const val UNREAD_CHAPTER_COUNT = """
    CASE
        WHEN wh.manga_id IS NULL THEN (
            SELECT COUNT(*) FROM chapters c WHERE c.manga_id = m.manga_id
            GROUP BY c.branch ORDER BY COUNT(*) DESC LIMIT 1
        )
        WHEN current_chapter.chapter_id IS NOT NULL
            AND (furthest_chapter.chapter_id IS NULL OR NOT $FURTHEST_IS_AFTER_CURRENT) THEN (
            $CHAPTERS_AFTER_CURRENT
            + CASE WHEN wh.percent >= 0
                AND wh.percent * COALESCE(NULLIF(wh.chapters, 0), $CURRENT_BRANCH_CHAPTERS) + 0.0001
                    >= $CURRENT_BRANCH_CHAPTERS - $CHAPTERS_AFTER_CURRENT
                THEN 0 ELSE 1 END
        )
        WHEN furthest_chapter.chapter_id IS NOT NULL THEN ($CHAPTERS_AFTER_FURTHEST + 1)
    END
"""
