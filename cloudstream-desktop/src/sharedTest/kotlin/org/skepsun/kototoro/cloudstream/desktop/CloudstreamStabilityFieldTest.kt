package org.skepsun.kototoro.cloudstream.desktop

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorApi
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CloudstreamStabilityFieldTest {

	@Test
	fun `plugin subclasses initialize when Cloudstream hosts lack stability fields`() {
		for (base in listOf(Plugin::class.java, BasePlugin::class.java, MainAPI::class.java, ExtractorApi::class.java)) {
			val bytes = stabilityReader(base.name.replace('.', '/'))

			assertThrows<NoSuchFieldError>(base.name) { readStability(bytes) }
			assertEquals(8, readStability(PluginBytecodeRewriter.rewriteClass(bytes)), base.name)
		}
	}

	@Test
	fun `stability reads on plugin-owned classes are preserved`() {
		val bytes = stabilityReader("com/lagradost/cloudstream3/FixtureProvider")

		assertArrayEquals(bytes, PluginBytecodeRewriter.rewriteClass(bytes))
	}

	@Test
	fun `stability fields the host declares are kept whatever their access`() {
		val host = HostLoader(
			hostClass("fixture/host/Public", Opcodes.ACC_PUBLIC),
			hostClass("fixture/host/Protected", Opcodes.ACC_PROTECTED),
			hostClass("fixture/host/PackagePrivate", 0),
			hostClass("fixture/host/Private", Opcodes.ACC_PRIVATE),
			// Declared by a superclass, and by a superinterface: found as the JVM resolves fields.
			hostClass("fixture/host/Inherited", null, superName = "fixture/host/Protected"),
			hostInterface("fixture/host/Stable"),
			hostClass("fixture/host/FromInterface", null, interfaces = arrayOf("fixture/host/Stable")),
			hostClass("fixture/host/Missing", null),
		)
		for (owner in listOf("Public", "Protected", "PackagePrivate", "Private", "Inherited", "FromInterface")) {
			val bytes = stabilityReader("fixture/host/$owner")
			assertArrayEquals(bytes, PluginBytecodeRewriter.rewriteClass(bytes, host), owner)
		}
		// Outside Cloudstream's packages too: any class the host defines without the field.
		val missing = stabilityReader("fixture/host/Missing")
		assertFalse(missing.contentEquals(PluginBytecodeRewriter.rewriteClass(missing, host)))
	}

	@Test
	fun `a plugin's own stability fields are read as they are`(@TempDir directory: Path) {
		// As Compose compiles a plugin: a provider extending the host's Plugin, and a subclass of that provider.
		val provider = "fixture/plugin/Provider"
		val source = directory.resolve("plugin.jar")
		ZipOutputStream(Files.newOutputStream(source)).use { zip ->
			for ((name, bytes) in listOf(
				provider to stabilityReader(Plugin::class.java.name.replace('.', '/'), provider, own = 1),
				"fixture/plugin/Subclass" to stabilityReader(provider, "fixture/plugin/Subclass"),
			)) {
				zip.putNextEntry(ZipEntry("$name.class"))
				zip.write(bytes)
				zip.closeEntry()
			}
		}
		val rewritten = directory.resolve("rewritten.jar")
		PluginBytecodeRewriter.rewrite(source, rewritten, javaClass.classLoader)

		URLClassLoader(arrayOf(rewritten.toUri().toURL()), javaClass.classLoader).use { loader ->
			// Plugin.$stable is missing and read as 8; the provider's own field (8 | 1) is read, not replaced.
			assertEquals(9, loader.loadClass("fixture.plugin.Provider").getField("\$stable").getInt(null))
			assertEquals(9, loader.loadClass("fixture.plugin.Subclass").getField("\$stable").getInt(null))
		}
	}

	@Test
	fun `a rewrite is redone once the host declares a field it lacked`(@TempDir directory: Path) {
		val source = directory.resolve("plugin.jar")
		ZipOutputStream(Files.newOutputStream(source)).use { zip ->
			zip.putNextEntry(ZipEntry("fixture/StabilityReader.class"))
			zip.write(stabilityReader("fixture/host/Base"))
			zip.closeEntry()
		}
		val lacking = HostLoader(hostClass("fixture/host/Base", null))
		val declaring = HostLoader(hostClass("fixture/host/Base", Opcodes.ACC_PUBLIC))
		val rewritten = directory.resolve("rewritten.jar")

		assertFalse(PluginBytecodeRewriter.isCurrent(rewritten, lacking))
		PluginBytecodeRewriter.rewrite(source, rewritten, lacking)
		assertTrue(PluginBytecodeRewriter.isCurrent(rewritten, lacking))
		assertFalse(PluginBytecodeRewriter.isCurrent(rewritten, declaring))

		Files.delete(directory.resolve("rewritten.jar.host"))
		assertFalse(PluginBytecodeRewriter.isCurrent(rewritten, lacking))
	}

	@Test
	fun `host classes whose other field types are missing are still resolved`() {
		// A trimmed host: a field's type is not there, which reflection over the declared fields cannot get past.
		val host = HostLoader(
			hostClass("fixture/host/TrimmedMissing", null, unloadableField = true),
			hostClass("fixture/host/TrimmedStable", Opcodes.ACC_PROTECTED, unloadableField = true),
			hostClass("fixture/host/TrimmedSubclass", null, superName = "fixture/host/TrimmedStable"),
		)
		val missing = stabilityReader("fixture/host/TrimmedMissing")
		assertFalse(missing.contentEquals(PluginBytecodeRewriter.rewriteClass(missing, host)))
		for (owner in listOf("TrimmedStable", "TrimmedSubclass")) {
			val bytes = stabilityReader("fixture/host/$owner")
			assertArrayEquals(bytes, PluginBytecodeRewriter.rewriteClass(bytes, host), owner)
		}
	}

	@Test
	fun `a jar that could not be replaced is not trusted`(@TempDir directory: Path) {
		val source = pluginJar(directory, stabilityReader("fixture/host/Base"))
		val host = HostLoader(hostClass("fixture/host/Base", null))
		val rewritten = directory.resolve("rewritten.jar")
		PluginBytecodeRewriter.rewrite(source, rewritten, host)
		assertTrue(PluginBytecodeRewriter.isCurrent(rewritten, host))

		// The old jar cannot be replaced (as a jar a loader holds open on Windows): its record must not survive.
		Files.delete(rewritten)
		Files.createDirectories(rewritten).resolve("held").let(Files::createFile)
		assertThrows<java.io.IOException> { PluginBytecodeRewriter.rewrite(source, rewritten, host) }
		assertFalse(Files.exists(directory.resolve("rewritten.jar.host")))
	}

	@Test
	fun `an unreadable record is not current`(@TempDir directory: Path) {
		val source = pluginJar(directory, stabilityReader("fixture/host/Base"))
		val host = HostLoader(hostClass("fixture/host/Base", null))
		val rewritten = directory.resolve("rewritten.jar")
		PluginBytecodeRewriter.rewrite(source, rewritten, host)

		Files.write(directory.resolve("rewritten.jar.host"), byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x3D))
		assertFalse(PluginBytecodeRewriter.isCurrent(rewritten, host))
	}

	private fun pluginJar(directory: Path, reader: ByteArray): Path {
		val source = directory.resolve("plugin.jar")
		ZipOutputStream(Files.newOutputStream(source)).use { zip ->
			zip.putNextEntry(ZipEntry("fixture/StabilityReader.class"))
			zip.write(reader)
			zip.closeEntry()
		}
		return source
	}

	private class HostLoader(vararg classes: Pair<String, ByteArray>) : ClassLoader(null) {
		private val classes = classes.associate { (name, bytes) -> name.replace('/', '.') to bytes }

		override fun findClass(name: String): Class<*> {
			val bytes = classes[name] ?: throw ClassNotFoundException(name)
			return defineClass(name, bytes, 0, bytes.size)
		}

		override fun getResourceAsStream(name: String): java.io.InputStream? =
			classes[name.removeSuffix(".class").replace('/', '.')]?.inputStream() ?: super.getResourceAsStream(name)
	}

	/** A host class; with [fieldAccess], it declares `static int $stable` with that access. */
	private fun hostClass(
		name: String,
		fieldAccess: Int?,
		superName: String = "java/lang/Object",
		interfaces: Array<String>? = null,
		unloadableField: Boolean = false,
	): Pair<String, ByteArray> {
		val writer = ClassWriter(0)
		writer.visit(Opcodes.V11, Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, name, null, superName, interfaces)
		if (fieldAccess != null) {
			writer.visitField(fieldAccess or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "\$stable", "I", null, 0).visitEnd()
		}
		if (unloadableField) {
			writer.visitField(Opcodes.ACC_PRIVATE, "absent", "Lfixture/host/Absent;", null, null).visitEnd()
		}
		writer.visitEnd()
		return name to writer.toByteArray()
	}

	private fun hostInterface(name: String): Pair<String, ByteArray> {
		val writer = ClassWriter(0)
		writer.visit(Opcodes.V11, Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_INTERFACE, name, null,
			"java/lang/Object", null)
		writer.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "\$stable", "I", null, 0)
			.visitEnd()
		writer.visitEnd()
		return name to writer.toByteArray()
	}

	private fun readStability(bytes: ByteArray): Int {
		val type = object : ClassLoader(javaClass.classLoader) {
			fun define() = defineClass("fixture.StabilityReader", bytes, 0, bytes.size)
		}.define()
		return type.getField("\$stable").getInt(null)
	}

	// Model the GETSTATIC in a Compose-generated subclass initializer without a Compose dependency.
	private fun stabilityReader(base: String, name: String = "fixture/StabilityReader", own: Int = 0): ByteArray {
		val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
		writer.visit(Opcodes.V11, Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, name, null, base, null)
		writer.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "\$stable", "I", null, null)
			.visitEnd()
		writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null).apply {
			visitCode()
			visitFieldInsn(Opcodes.GETSTATIC, base, "\$stable", "I")
			if (own != 0) {
				visitLdcInsn(own)
				visitInsn(Opcodes.IOR)
			}
			visitFieldInsn(Opcodes.PUTSTATIC, name, "\$stable", "I")
			visitInsn(Opcodes.RETURN)
			visitMaxs(0, 0)
			visitEnd()
		}
		writer.visitEnd()
		return writer.toByteArray()
	}
}
