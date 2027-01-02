package org.skepsun.kototoro.download.ui.worker

import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PreparedSuperResolutionOutputsTest {
    @TempDir lateinit var dir: Path

    @Test fun `unsupported page or missing or empty output is not prepared`() {
        val outputs = PreparedSuperResolutionOutputs()
        assertFalse(outputs.record(null))
        val file = dir.resolve("page.jpg").toFile()
        assertFalse(outputs.record(file))
        assertTrue(file.createNewFile())
        assertFalse(outputs.record(file))
        assertFalse(outputs.record(dir.toFile()))
    }

    @Test fun `final accounting finds earlier evictions and truncated pages`() {
        val outputs = PreparedSuperResolutionOutputs()
        val files = (1..4).map { dir.resolve("page-$it.jpg").toFile().apply { writeBytes(byteArrayOf(1)) } }
        files.forEach { assertTrue(outputs.record(it)) }
        assertTrue(outputs.record(files.first()))
        assertEquals(0, outputs.missingCount())
        assertTrue(files.first().delete())
        files[1].writeBytes(byteArrayOf())
        assertEquals(2, outputs.missingCount())
    }
}
