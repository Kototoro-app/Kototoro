package org.skepsun.kototoro.migration.work

import kotlinx.serialization.Serializable
import org.skepsun.kototoro.backups.data.model.ContentBackup
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.MangaWithTags
import org.skepsun.kototoro.core.db.entity.toContent
import org.skepsun.kototoro.core.db.entity.toEntities
import org.skepsun.kototoro.core.db.entity.toEntity
import org.skepsun.kototoro.migration.domain.MergeDuplicateStep
import org.skepsun.kototoro.parsers.model.Content

@Serializable
sealed interface MigrationBatchItem {
    @Serializable
    data class Migrate(
        val originId: Long,
        val target: MigrationTarget,
        val originSource: String? = null,
        val originUrl: String? = null,
        val originPublicUrl: String? = null,
    ) : MigrationBatchItem {
        fun requireOrigin(content: Content) {
            require(content.id == originId && (originSource == null || content.source.name == originSource)) {
                "The original work changed after this migration was queued"
            }
            if (!originUrl.isNullOrBlank() || !originPublicUrl.isNullOrBlank()) {
                require((!originUrl.isNullOrBlank() && content.url == originUrl) ||
                    (!originPublicUrl.isNullOrBlank() && content.publicUrl == originPublicUrl)) {
                    "The original work changed after this migration was queued"
                }
            }
        }
    }

    @Serializable
    data class Merge(val groupKey: String, val keepId: Long, val steps: List<MergeDuplicateStep>) : MigrationBatchItem
}

/** The exact candidate approved in the UI, including source metadata and already fetched chapters. */
@Serializable
data class MigrationTarget(
    val content: ContentBackup,
    val description: String?,
    val sourceData: String?,
    val chapters: List<MigrationChapter>?,
) {
    constructor(target: Content) : this(
        content = ContentBackup(MangaWithTags(target.toEntity(), target.tags.toEntities())),
        description = target.description,
        sourceData = target.sourceData,
        chapters = target.chapters?.withIndex()?.toEntities(target.id)?.map(::MigrationChapter),
    )

    fun toContent(): Content = MangaWithTags(
        manga = content.toEntity().copy(description = description, sourceData = sourceData),
        tags = content.tags.map { it.toEntity() },
    ).toContent(chapters?.mapIndexed { index, chapter -> chapter.toEntity(content.id, index) })
}

@Serializable
data class MigrationChapter(
    val id: Long,
    val title: String,
    val number: Float,
    val volume: Int,
    val url: String,
    val scanlator: String?,
    val uploadDate: Long,
    val branch: String?,
    val source: String,
    val sourceData: String?,
) {
    constructor(chapter: ChapterEntity) : this(
        chapter.chapterId, chapter.title, chapter.number, chapter.volume, chapter.url,
        chapter.scanlator, chapter.uploadDate, chapter.branch, chapter.source, chapter.sourceData,
    )

    fun toEntity(mangaId: Long, index: Int) = ChapterEntity(
        id, mangaId, title, number, volume, url, scanlator, uploadDate, branch, source, index, sourceData,
    )
}
