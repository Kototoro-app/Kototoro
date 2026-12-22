package org.skepsun.kototoro.source.ireader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class IReaderClassLoaderTest {
    @TempDir lateinit var root: Path

    /** What dex2jar writes for `Comparator.naturalOrder()`: an invokestatic through a plain Methodref. */
    private fun jar(): Path {
        val writer = ClassWriter(ClassWriter.COMPUTE_FRAMES or ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "fixture/Caller", null, "java/lang/Object", null)
        writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "call", "()Ljava/lang/Object;", null, null).apply {
            visitCode()
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Comparator", "naturalOrder", "()Ljava/util/Comparator;", false)
            visitInsn(Opcodes.ARETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return root.resolve("caller.jar").also { path ->
            ZipOutputStream(Files.newOutputStream(path)).use { zip ->
                zip.putNextEntry(ZipEntry("fixture/Caller.class"))
                zip.write(writer.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun call(loader: ClassLoader) = loader.loadClass("fixture.Caller").getMethod("call").invoke(null)

    @Test
    fun `static interface calls from converted DEX are repaired at load time`() {
        val jar = jar()
        URLClassLoader(arrayOf(jar.toUri().toURL()), javaClass.classLoader).use { plain ->
            val failure = assertThrows<InvocationTargetException> { call(plain) }
            assertEquals(IncompatibleClassChangeError::class.java, failure.targetException.javaClass)
        }
        IReaderClassLoader(jar, javaClass.classLoader).use { repaired ->
            assertEquals(java.util.Comparator.naturalOrder<String>(), call(repaired))
        }
    }
}
