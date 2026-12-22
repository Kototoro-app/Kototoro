package org.skepsun.kototoro.source.ireader

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Parent-first loader for one converted IReader extension that repairs what DEX cannot say: a DEX `invoke-static`
 * does not record whether its owner is an interface, so dex2jar writes a `Methodref` even for static interface methods
 * (the `fetch$default` helpers Kotlin puts on IReader's `BrowserEngineInterface`), which the JVM rejects with
 * IncompatibleClassChangeError. Android's ART accepts both forms. Each class is read once at definition time and such
 * calls are marked as interface calls when their owner (in the extension or the host) really is an interface.
 */
internal class IReaderClassLoader(path: Path, parent: ClassLoader) :
    URLClassLoader(arrayOf(path.toUri().toURL()), parent) {
    private val interfaces = ConcurrentHashMap<String, Boolean>()

    override fun findClass(name: String): Class<*> {
        val resource = name.replace('.', '/') + ".class"
        val bytes = findResource(resource)?.openStream()?.use { it.readBytes() } ?: throw ClassNotFoundException(name)
        // Without ASM on the host (it ships with dex-convert's dex2jar) the class is defined as converted.
        val repaired = try { repair(bytes) } catch (_: NoClassDefFoundError) { bytes }
        return defineClass(name, repaired, 0, repaired.size)
    }

    private fun repair(bytes: ByteArray): ByteArray {
        val reader = ClassReader(bytes)
        val writer = ClassWriter(reader, 0)
        var changed = false
        reader.accept(object : ClassVisitor(Opcodes.ASM9, writer) {
            override fun visitMethod(
                access: Int, name: String?, descriptor: String?, signature: String?, exceptions: Array<out String>?,
            ): MethodVisitor {
                val next = super.visitMethod(access, name, descriptor, signature, exceptions)
                return object : MethodVisitor(Opcodes.ASM9, next) {
                    override fun visitMethodInsn(
                        opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean,
                    ) {
                        val itf = isInterface || (opcode == Opcodes.INVOKESTATIC && isInterface(owner))
                        if (itf != isInterface) changed = true
                        super.visitMethodInsn(opcode, owner, name, descriptor, itf)
                    }
                }
            }
        }, 0)
        return if (changed) writer.toByteArray() else bytes
    }

    /** Without initializing anything: the extension's own class file, else the host's already loadable class. */
    private fun isInterface(owner: String): Boolean = interfaces.getOrPut(owner) {
        val own = findResource("$owner.class")
        if (own != null) {
            own.openStream().use { ClassReader(it).access and Opcodes.ACC_INTERFACE != 0 }
        } else {
            runCatching { Class.forName(owner.replace('/', '.'), false, parent).isInterface }.getOrDefault(false)
        }
    }
}
