package org.skepsun.kototoro.scrobbling.common.data

private const val SCROBBLING_SCORE_LOCAL_MANGA = 8
private const val SCROBBLING_SCORE_RATING = 4
private const val SCROBBLING_SCORE_COMMENT = 2
private const val SCROBBLING_SCORE_PROGRESS = 1
private const val SCROBBLING_SCORE_REMOTE_PREVIEW = 1
private const val SCROBBLING_SCORE_MEDIA_TYPE = 1

/** The entry that holds most of what the reader recorded, when a work has several on one site. */
fun List<ScrobblingEntity>.preferredScrobblingEntity(): ScrobblingEntity? {
    return maxWithOrNull(
        compareBy<ScrobblingEntity> { it.scrobblingOwnershipScore() }
            .thenBy { if (it.mangaId != 0L) 1 else 0 }
            .thenBy { if (it.mediaType.isNotBlank()) 1 else 0 }
            .thenBy { if (!it.remoteTitle.isNullOrBlank() || !it.remoteCoverUrl.isNullOrBlank() || !it.remoteUrl.isNullOrBlank()) 1 else 0 }
            .thenBy { it.mangaId }
            .thenBy { it.id },
    )
}

private fun ScrobblingEntity.scrobblingOwnershipScore(): Int {
    var score = 0
    if (mangaId != 0L) score += SCROBBLING_SCORE_LOCAL_MANGA
    if (rating > 0f) score += SCROBBLING_SCORE_RATING
    if (!comment.isNullOrBlank()) score += SCROBBLING_SCORE_COMMENT
    if (chapter > 0) score += SCROBBLING_SCORE_PROGRESS
    if (!remoteTitle.isNullOrBlank() || !remoteCoverUrl.isNullOrBlank() || !remoteUrl.isNullOrBlank()) {
        score += SCROBBLING_SCORE_REMOTE_PREVIEW
    }
    if (mediaType.isNotBlank()) score += SCROBBLING_SCORE_MEDIA_TYPE
    return score
}
