package org.skepsun.kototoro.cloudstream.desktop

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorApi
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes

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

	private fun readStability(bytes: ByteArray): Int {
		val type = object : ClassLoader(javaClass.classLoader) {
			fun define() = defineClass("fixture.StabilityReader", bytes, 0, bytes.size)
		}.define()
		return type.getField("\$stable").getInt(null)
	}

	// Model the GETSTATIC in a Compose-generated subclass initializer without a Compose dependency.
	private fun stabilityReader(base: String): ByteArray {
		val name = "fixture/StabilityReader"
		val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
		writer.visit(Opcodes.V11, Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, name, null, base, null)
		writer.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "\$stable", "I", null, null)
			.visitEnd()
		writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null).apply {
			visitCode()
			visitFieldInsn(Opcodes.GETSTATIC, base, "\$stable", "I")
			visitFieldInsn(Opcodes.PUTSTATIC, name, "\$stable", "I")
			visitInsn(Opcodes.RETURN)
			visitMaxs(0, 0)
			visitEnd()
		}
		writer.visitEnd()
		return writer.toByteArray()
	}
}
