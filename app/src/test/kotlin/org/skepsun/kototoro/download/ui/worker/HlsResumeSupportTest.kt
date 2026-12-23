package org.skepsun.kototoro.download.ui.worker

import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.BufferedSink
import okio.buffer
import okio.sink
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Path

class HlsResumeSupportTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun cancellationInOnProgressDoesNotDuplicateCommittedSegment(): Unit = runBlocking {
        val dir = tempDir.toFile()
        val outputFile = File(dir, "episode.ts")
        val stateFile = File(dir, "episode.ts.state")
        val target = UniFileHlsOutputTarget(
            outputFile = requireNotNull(UniFile.fromFile(outputFile)),
            stateFile = requireNotNull(UniFile.fromFile(stateFile)),
        )
        val mediaUrl = "https://example.com/playlist.m3u8"
        val segments = listOf(
            "seg0-aaaa".encodeToByteArray(),
            "seg1-bbbbbb".encodeToByteArray(),
            "seg2-cccccccc".encodeToByteArray(),
            "seg3-dddddddddd".encodeToByteArray(),
        )

        var cancelled = false
        try {
            writeHlsSegmentsWithResume(
                target = target,
                mediaUrl = mediaUrl,
                totalSegments = segments.size,
                priorTotalBytes = { null },
                onProgress = { cur, _, _ ->
                    if (cur == 2) {
                        throw CancellationException("Simulated WorkManager constraint loss")
                    }
                },
            ) { resumeIndex, onSegment ->
                for (i in resumeIndex until segments.size) {
                    onSegment(i, segments[i])
                }
            }
        } catch (_: CancellationException) {
            cancelled = true
        }

        cancelled shouldBe true
        stateFile.exists() shouldBe true
        stateFile.readLines() shouldBe listOf(
            mediaUrl,
            "2",
            (segments[0].size + segments[1].size).toString(),
        )

        val resumedIndices = mutableListOf<Int>()
        writeHlsSegmentsWithResume(
            target = target,
            mediaUrl = mediaUrl,
            totalSegments = segments.size,
            priorTotalBytes = { null },
            onProgress = { _, _, _ -> },
        ) { resumeIndex, onSegment ->
            for (i in resumeIndex until segments.size) {
                resumedIndices += i
                onSegment(i, segments[i])
            }
        }

        resumedIndices shouldBe listOf(2, 3)
        stateFile.exists() shouldBe false
        outputFile.readBytes() shouldBe segments.reduce { acc, bytes -> acc + bytes }
    }

    @Test
    fun localStorageTruncatesUncommittedTrailingBytesAfterCrashWindow(): Unit = runBlocking {
        val dir = tempDir.toFile()
        val outputFile = File(dir, "episode.ts")
        val stateFile = File(dir, "episode.ts.state")
        val mediaUrl = "https://example.com/playlist.m3u8"
        val segments = listOf(
            "seg0-1111".encodeToByteArray(),
            "seg1-222222".encodeToByteArray(),
            "seg2-33333333".encodeToByteArray(),
        )

        // Simulate seg1 flushed to outputFile before .state was updated from index 1 -> 2.
        outputFile.writeBytes(segments[0] + segments[1])
        stateFile.writeText(formatHlsResumeState(mediaUrl, nextSegmentIndex = 1, writtenBytes = segments[0].size.toLong()))

        val target = UniFileHlsOutputTarget(
            outputFile = requireNotNull(UniFile.fromFile(outputFile)),
            stateFile = requireNotNull(UniFile.fromFile(stateFile)),
        )

        val resumedIndices = mutableListOf<Int>()
        writeHlsSegmentsWithResume(
            target = target,
            mediaUrl = mediaUrl,
            totalSegments = segments.size,
            priorTotalBytes = { null },
            onProgress = { _, _, _ -> },
        ) { resumeIndex, onSegment ->
            for (i in resumeIndex until segments.size) {
                resumedIndices += i
                onSegment(i, segments[i])
            }
        }

        resumedIndices shouldBe listOf(1, 2)
        outputFile.readBytes() shouldBe segments.reduce { acc, bytes -> acc + bytes }
    }

    @Test
    fun nonTruncatableStorageResetsWhenOutputExceedsRecordedStateBytes(): Unit = runBlocking {
        val dir = tempDir.toFile()
        val outputFile = File(dir, "episode.ts")
        val stateFile = File(dir, "episode.ts.state")
        val mediaUrl = "https://example.com/playlist.m3u8"
        val segments = listOf(
            "seg0-aaaa".encodeToByteArray(),
            "seg1-bbbb".encodeToByteArray(),
            "seg2-cccc".encodeToByteArray(),
        )

        outputFile.writeBytes(segments[0] + segments[1])
        stateFile.writeText(formatHlsResumeState(mediaUrl, nextSegmentIndex = 1, writtenBytes = segments[0].size.toLong()))

        val nonTruncatableTarget = object : HlsOutputTarget {
            override fun length(): Long = outputFile.length()

            override fun openSink(append: Boolean): BufferedSink =
                java.io.FileOutputStream(outputFile, append).sink().buffer()

            override fun truncateTo(size: Long): Boolean {
                if (size != 0L) return false
                outputFile.writeBytes(ByteArray(0))
                return true
            }

            override fun readStateLines(): List<String>? =
                stateFile.takeIf { it.exists() }?.readLines()

            override fun writeState(content: String) {
                stateFile.writeText(content)
            }

            override fun deleteState() {
                stateFile.delete()
            }
        }

        val resumedIndices = mutableListOf<Int>()
        writeHlsSegmentsWithResume(
            target = nonTruncatableTarget,
            mediaUrl = mediaUrl,
            totalSegments = segments.size,
            priorTotalBytes = { null },
            onProgress = { _, _, _ -> },
        ) { resumeIndex, onSegment ->
            for (i in resumeIndex until segments.size) {
                resumedIndices += i
                onSegment(i, segments[i])
            }
        }

        resumedIndices shouldBe listOf(0, 1, 2)
        outputFile.readBytes() shouldBe segments.reduce { acc, bytes -> acc + bytes }
    }

    @Test
    fun legacyTwoLineStateRemainsCompatible(): Unit = runBlocking {
        val dir = tempDir.toFile()
        val outputFile = File(dir, "episode.ts")
        val stateFile = File(dir, "episode.ts.state")
        val mediaUrl = "https://example.com/playlist.m3u8"
        val segments = listOf(
            "seg0".encodeToByteArray(),
            "seg1".encodeToByteArray(),
            "seg2".encodeToByteArray(),
        )

        outputFile.writeBytes(segments[0] + segments[1])
        stateFile.writeText("$mediaUrl\n2")

        val target = UniFileHlsOutputTarget(
            outputFile = requireNotNull(UniFile.fromFile(outputFile)),
            stateFile = requireNotNull(UniFile.fromFile(stateFile)),
        )

        val resumedIndices = mutableListOf<Int>()
        writeHlsSegmentsWithResume(
            target = target,
            mediaUrl = mediaUrl,
            totalSegments = segments.size,
            priorTotalBytes = { null },
            onProgress = { _, _, _ -> },
        ) { resumeIndex, onSegment ->
            for (i in resumeIndex until segments.size) {
                resumedIndices += i
                onSegment(i, segments[i])
            }
        }

        resumedIndices shouldBe listOf(2)
        outputFile.readBytes() shouldBe segments.reduce { acc, bytes -> acc + bytes }
    }

    @Test
    fun truncatedOutputOrMismatchedUrlResetsToZero() {
        val dir = tempDir.toFile()
        val outputFile = File(dir, "episode.ts")
        val stateFile = File(dir, "episode.ts.state")
        val mediaUrl = "https://example.com/playlist.m3u8"
        val target = UniFileHlsOutputTarget(
            outputFile = requireNotNull(UniFile.fromFile(outputFile)),
            stateFile = requireNotNull(UniFile.fromFile(stateFile)),
        )

        outputFile.writeBytes(ByteArray(40))
        stateFile.writeText(formatHlsResumeState(mediaUrl, nextSegmentIndex = 2, writtenBytes = 100L))
        prepareHlsResume(target, mediaUrl, totalSegments = 5) shouldBe HlsResumePlan(0, 0L)
        outputFile.length() shouldBe 0L

        outputFile.writeBytes(ByteArray(50))
        stateFile.writeText(formatHlsResumeState("https://example.com/other.m3u8", nextSegmentIndex = 2, writtenBytes = 50L))
        prepareHlsResume(target, mediaUrl, totalSegments = 5) shouldBe HlsResumePlan(0, 0L)
        outputFile.length() shouldBe 0L
    }

    @Test
    fun outOfOrderWindowLoadsCommitInOrderAndResumeAfterAFailure(): Unit = runBlocking {
        val outputFile = File(tempDir.toFile(), "episode.ts")
        val stateFile = File(tempDir.toFile(), "episode.ts.state")
        val target = UniFileHlsOutputTarget(
            outputFile = requireNotNull(UniFile.fromFile(outputFile)),
            stateFile = requireNotNull(UniFile.fromFile(stateFile)),
        )
        val segments = List(20) { index -> ByteArray(100 + index) { index.toByte() } }
        val requested = mutableListOf<Int>()
        suspend fun run(failAt: Int?) = writeHlsSegmentsWithResume(
            target = target,
            mediaUrl = "https://example.com/playlist.m3u8",
            totalSegments = segments.size,
            priorTotalBytes = { null },
            onProgress = { _, _, _ -> },
        ) { resumeIndex, onSegment ->
            loadInOrder(
                indices = resumeIndex until segments.size,
                limits = { DownloadPolicy.HLS_WINDOW },
                load = { index ->
                    requested += index
                    delay(if (index % 4 == 0) 20 else 1)
                    if (index == failAt) throw IOException("segment $index")
                    segments[index]
                },
                consume = onSegment,
            )
        }

        runCatching { run(failAt = 9) }.exceptionOrNull()?.message shouldBe "segment 9"
        stateFile.readLines()[1] shouldBe "9"
        outputFile.length() shouldBe segments.take(9).sumOf { it.size }.toLong()

        requested.clear()
        run(failAt = null)

        requested.min() shouldBe 9
        stateFile.exists() shouldBe false
        outputFile.readBytes() shouldBe segments.reduce { acc, bytes -> acc + bytes }
    }
}
