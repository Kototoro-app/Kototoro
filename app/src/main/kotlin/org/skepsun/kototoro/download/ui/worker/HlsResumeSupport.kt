package org.skepsun.kototoro.download.ui.worker

import com.hippo.unifile.UniFile
import okio.BufferedSink
import okio.buffer
import okio.sink
import org.skepsun.kototoro.download.domain.DownloadByteProgress
import java.io.RandomAccessFile

internal data class HlsResumeState(
    val mediaUrl: String,
    val nextSegmentIndex: Int,
    val expectedBytes: Long?,
)

internal data class HlsResumePlan(
    val resumeIndex: Int,
    val writtenBytes: Long,
)

internal interface HlsOutputTarget {
    fun length(): Long
    fun openSink(append: Boolean): BufferedSink
    fun truncateTo(size: Long): Boolean
    fun readStateLines(): List<String>?
    fun writeState(content: String)
    fun deleteState()
}

internal class UniFileHlsOutputTarget(
    private val outputFile: UniFile,
    private val stateFile: UniFile?,
) : HlsOutputTarget {

    override fun length(): Long = outputFile.length().coerceAtLeast(0L)

    override fun openSink(append: Boolean): BufferedSink = outputFile.openOutputStream(append).sink().buffer()

    override fun truncateTo(size: Long): Boolean {
        if (size == 0L) {
            return runCatching {
                outputFile.openOutputStream(false).use { it.flush() }
                outputFile.length() == 0L
            }.getOrDefault(false)
        }
        val path = outputFile.filePath ?: return false
        return runCatching {
            RandomAccessFile(path, "rw").use { it.setLength(size) }
            outputFile.length() == size
        }.getOrDefault(false)
    }

    override fun readStateLines(): List<String>? = stateFile
        ?.takeIf { it.exists() && it.length() > 0L }
        ?.let { file ->
            runCatching {
                file.openInputStream().bufferedReader().use { it.readLines() }
            }.getOrNull()
        }

    override fun writeState(content: String) {
        stateFile?.openOutputStream(false)?.bufferedWriter()?.use { writer ->
            writer.write(content)
        }
    }

    override fun deleteState() {
        stateFile?.delete()
    }
}

internal fun parseHlsResumeState(
    lines: List<String>,
    mediaUrl: String,
    totalSegments: Int,
): HlsResumeState? {
    if (lines.firstOrNull() != mediaUrl) {
        return null
    }
    val nextIndex = lines.getOrNull(1)
        ?.trim()
        ?.toIntOrNull()
        ?.coerceIn(0, totalSegments)
        ?: return null
    val expectedBytes = lines.getOrNull(2)
        ?.trim()
        ?.toLongOrNull()
        ?.takeIf { it >= 0L }
    return HlsResumeState(
        mediaUrl = mediaUrl,
        nextSegmentIndex = nextIndex,
        expectedBytes = expectedBytes,
    )
}

internal fun formatHlsResumeState(
    mediaUrl: String,
    nextSegmentIndex: Int,
    writtenBytes: Long,
): String = buildString {
    append(mediaUrl)
    append('\n')
    append(nextSegmentIndex)
    append('\n')
    append(writtenBytes)
}

internal fun prepareHlsResume(
    target: HlsOutputTarget,
    mediaUrl: String,
    totalSegments: Int,
): HlsResumePlan {
    val state = target.readStateLines()?.let { parseHlsResumeState(it, mediaUrl, totalSegments) }
    val actualLength = target.length().coerceAtLeast(0L)
    if (state == null || state.nextSegmentIndex <= 0) {
        if (actualLength > 0L) {
            target.truncateTo(0L)
        }
        return HlsResumePlan(resumeIndex = 0, writtenBytes = 0L)
    }
    val expectedBytes = state.expectedBytes
    if (expectedBytes == null) {
        // Backward compatibility with legacy 2-line .state files (mediaUrl + nextSegmentIndex).
        return if (actualLength > 0L) {
            HlsResumePlan(resumeIndex = state.nextSegmentIndex, writtenBytes = actualLength)
        } else {
            HlsResumePlan(resumeIndex = 0, writtenBytes = 0L)
        }
    }
    if (expectedBytes == 0L || actualLength < expectedBytes) {
        if (actualLength > 0L) {
            target.truncateTo(0L)
        }
        return HlsResumePlan(resumeIndex = 0, writtenBytes = 0L)
    }
    if (actualLength == expectedBytes) {
        return HlsResumePlan(resumeIndex = state.nextSegmentIndex, writtenBytes = expectedBytes)
    }
    // actualLength > expectedBytes: output was flushed before .state was updated (e.g. process kill).
    return if (target.truncateTo(expectedBytes)) {
        HlsResumePlan(resumeIndex = state.nextSegmentIndex, writtenBytes = expectedBytes)
    } else {
        target.truncateTo(0L)
        HlsResumePlan(resumeIndex = 0, writtenBytes = 0L)
    }
}

internal suspend fun writeHlsSegmentsWithResume(
    target: HlsOutputTarget,
    mediaUrl: String,
    totalSegments: Int,
    priorTotalBytes: () -> Long?,
    onProgress: suspend (Int, Int, DownloadByteProgress) -> Unit,
    forEachBatch: suspend (
        resumeIndex: Int,
        onSegment: suspend (segmentIndex: Int, decrypted: ByteArray) -> Unit,
    ) -> Unit,
) {
    val plan = prepareHlsResume(target, mediaUrl, totalSegments)
    var writtenTotal = plan.writtenBytes
    val total = totalSegments.coerceAtLeast(1)
    target.openSink(append = plan.resumeIndex > 0).use { sink ->
        onProgress(
            plan.resumeIndex,
            total,
            DownloadByteProgress.forSegments(writtenTotal, plan.resumeIndex, total, priorTotalBytes()),
        )
        forEachBatch(plan.resumeIndex) { segmentIndex, decrypted ->
            sink.write(decrypted)
            sink.flush()
            writtenTotal += decrypted.size.toLong()
            // Commit .state after flushing segment bytes and before suspending on onProgress,
            // so coroutine cancellation inside onProgress cannot leave output ahead of .state.
            target.writeState(formatHlsResumeState(mediaUrl, segmentIndex + 1, writtenTotal))
            onProgress(
                segmentIndex + 1,
                total,
                DownloadByteProgress.forSegments(writtenTotal, segmentIndex + 1, total, priorTotalBytes()),
            )
        }
    }
    target.deleteState()
}
