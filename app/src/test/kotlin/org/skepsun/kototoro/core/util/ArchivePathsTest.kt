package org.skepsun.kototoro.core.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class ArchivePathsTest {

	@TempDir
	lateinit var root: File

	@Test
	fun `entries inside the destination resolve under it`() {
		val dest = File(root, "model").apply { mkdirs() }

		assertEquals(File(dest, "det.nb").canonicalFile, archiveEntryFile(dest, "det.nb"))
		assertEquals(File(dest, "sub/rec.nb").canonicalFile, archiveEntryFile(dest, "sub\\rec.nb"))
		assertEquals(File(dest, "abs/cls.nb").canonicalFile, archiveEntryFile(dest, "/abs/cls.nb"))
		assertEquals(File(dest, "a.nb").canonicalFile, archiveEntryFile(dest, "sub/../a.nb"))
	}

	@Test
	fun `a sibling directory sharing the destination's name prefix is refused`() {
		val dest = File(root, "model").apply { mkdirs() }

		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "../model-evil/file") }
		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "..\\model-evil\\file") }
		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "../../outside") }
	}

	@Test
	fun `a missing destination under a linked parent uses the real parent`() {
		val real = File(root, "real").apply { mkdirs() }
		val parent = Files.createSymbolicLink(root.resolve("parent").toPath(), real.toPath()).toFile()

		assertEquals(
			real.canonicalFile.resolve("new/model/file"),
			archiveEntryFile(parent.resolve("new/model"), "file"),
		)
	}

	@Test
	fun `a link that stays inside the destination is resolved`() {
		val dest = root.resolve("model").apply { mkdirs() }
		val data = dest.resolve("data").apply { mkdirs() }
		Files.createSymbolicLink(dest.resolve("link").toPath(), data.toPath())

		assertEquals(data.canonicalFile.resolve("file"), archiveEntryFile(dest, "link/file"))
	}

	@Test
	fun `a dangling link is refused even if its target would be inside the destination`() {
		val dest = root.resolve("model").apply { mkdirs() }
		Files.createSymbolicLink(dest.resolve("link").toPath(), dest.resolve("missing").toPath())

		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "link/file") }
	}

	@Test
	fun `every path component must stay within the destination`() {
		val dest = root.resolve("model").apply { mkdirs() }

		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "../model/file") }
		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "sub/../../model/file") }
	}

	@Test
	fun `a symbolic link inside the destination does not lead out of it`() {
		val dest = File(root, "model").apply { mkdirs() }
		val outside = File(root, "outside").apply { mkdirs() }
		Files.createSymbolicLink(File(dest, "link").toPath(), outside.toPath())

		assertThrows(SecurityException::class.java) { archiveEntryFile(dest, "link/file") }
	}
}
