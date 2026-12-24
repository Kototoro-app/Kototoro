package org.skepsun.kototoro.cloudstream.desktop

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.SimpleRemapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * What a converted plugin's classes are given on Windows in place of Android behaviour the host cannot provide:
 * - process exits throw ([PluginExits]) instead of closing Kototoro;
 * - `ActivityManager.MemoryInfo` is [DesktopMemoryInfo], filled by [DesktopActivityManager] from the machine's memory,
 *   as the compatibility runtime's class is a stub that throws.
 * - a Compose stability field (`$stable`) a plugin reads from a host class that does not declare it is read as
 *   unstable, as Compose itself does for classes it knows nothing about.
 * - preferences open through [CloudstreamPluginSettings], which notes the settings a plugin reads.
 *
 * Only plugins are rewritten: Android's classes stay as they are for everything else in the process.
 */
object PluginBytecodeRewriter {
	/** Bump when the rewrite changes: rewritten jars are cached under it. */
	const val VERSION = 5

	private const val COMPOSE_STABILITY_FIELD = "\$stable"
	private const val COMPOSE_UNSTABLE = 8

	private val exits = internalName(PluginExits::class.java)
	private val activityManager = internalName(DesktopActivityManager::class.java)
	private val memoryInfo = internalName(DesktopMemoryInfo::class.java)

	/** `getSharedPreferences` on any host context (an activity, the application, …): the plugin's own classes keep theirs. */
	private fun preferencesTarget(opcode: Int, owner: String, name: String, descriptor: String): Target? {
		val opens = opcode == Opcodes.INVOKEVIRTUAL && name == "getSharedPreferences" &&
			descriptor == "(Ljava/lang/String;I)Landroid/content/SharedPreferences;" &&
			(owner.startsWith("android/") || owner.startsWith("androidx/") || owner.startsWith("com/lagradost/cloudstream3/"))
		return if (opens) openPreferences else null
	}

	private val openPreferences = Target(
		internalName(CloudstreamPluginSettings::class.java), "open",
		"(Landroid/content/Context;Ljava/lang/String;I)Landroid/content/SharedPreferences;",
	)

	/** Android types a plugin's classes see as the host's stand-ins. */
	private val types = mapOf("android/app/ActivityManager\$MemoryInfo" to memoryInfo)

	/**
	 * (owner, name, descriptor after [types], opcode) of a call → the static method replacing it, which takes the
	 * receiver, if any, as its first argument; each leaves the stack as the call did.
	 */
	private val calls = mapOf(
		Call("java/lang/System", "exit", "(I)V", Opcodes.INVOKESTATIC) to Target(exits, "exit", "(I)V"),
		Call("java/lang/Runtime", "exit", "(I)V", Opcodes.INVOKEVIRTUAL) to
			Target(exits, "exit", "(Ljava/lang/Runtime;I)V"),
		Call("java/lang/Runtime", "halt", "(I)V", Opcodes.INVOKEVIRTUAL) to
			Target(exits, "halt", "(Ljava/lang/Runtime;I)V"),
		Call("kotlin/system/ProcessKt", "exitProcess", "(I)Ljava/lang/Void;", Opcodes.INVOKESTATIC) to
			Target(exits, "exitProcess", "(I)Ljava/lang/Void;"),
		Call("android/os/Process", "killProcess", "(I)V", Opcodes.INVOKESTATIC) to Target(exits, "killProcess", "(I)V"),
		Call("android/app/ActivityManager", "getMemoryInfo", "(L$memoryInfo;)V", Opcodes.INVOKEVIRTUAL) to
			Target(activityManager, "getMemoryInfo", "(Landroid/app/ActivityManager;L$memoryInfo;)V"),
	)

	/**
	 * Writes [source] to [target] with every class rewritten; other entries are copied as they are. What the rewrite
	 * found out about the host's stability fields is written next to [target] (see [isCurrent]).
	 */
	fun rewrite(source: Path, target: Path, host: ClassLoader = defaultHost) {
		val temporary = Files.createTempFile(target.toAbsolutePath().parent ?: Path.of("."), ".rewrite-", ".tmp")
		val stability = HostStability(host)
		try {
			ZipInputStream(Files.newInputStream(source)).use { input ->
				ZipOutputStream(Files.newOutputStream(temporary)).use { output ->
					while (true) {
						val entry = input.nextEntry ?: break
						val bytes = input.readBytes()
						output.putNextEntry(ZipEntry(entry.name).apply { time = 0 })
						output.write(if (entry.name.endsWith(".class")) rewriteClass(bytes, stability) else bytes)
						output.closeEntry()
					}
				}
			}
			// The old record goes before the jar is replaced and the new one only after: whatever fails in between (a
			// jar a loader holds open on Windows, a crash), a jar is never left with a record it was not written for,
			// and a jar without its record is converted again.
			Files.deleteIfExists(hostRecord(target))
			Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
			writeHostRecord(target, stability.lookups)
		} finally {
			Files.deleteIfExists(temporary)
		}
	}

	/**
	 * Whether [target], rewritten earlier, still matches [host]: every host class whose stability field the rewrite
	 * looked up still has it or still lacks it. A host updated to declare (or drop) one is rewritten for again, as
	 * the old jar would carry the constant in place of the real field (or read a field that is gone).
	 */
	fun isCurrent(target: Path, host: ClassLoader = defaultHost): Boolean {
		val record = hostRecord(target)
		if (!Files.isRegularFile(target) || !Files.isRegularFile(record)) return false
		val lines = try {
			Files.readAllLines(record, Charsets.UTF_8)
		} catch (_: IOException) {
			// Unreadable or not UTF-8: converted again rather than failing every load.
			return false
		}
		val stability = HostStability(host)
		return lines.filter(String::isNotBlank).all { line ->
			val owner = line.substringBeforeLast('=', "")
			owner.isNotEmpty() && stability.lacksField(owner).toString() == line.substringAfterLast('=')
		}
	}

	/** The class rewritten against [host]; the same bytes when nothing in it is. */
	fun rewriteClass(bytes: ByteArray, host: ClassLoader = defaultHost): ByteArray = rewriteClass(bytes, HostStability(host))

	/** Plugins are loaded by child loaders of this module's loader (CloudstreamPluginRegistry). */
	private val defaultHost: ClassLoader get() = javaClass.classLoader

	private fun hostRecord(target: Path): Path = target.resolveSibling("${target.fileName}.host")

	private fun writeHostRecord(target: Path, lookups: Map<String, Boolean>) {
		val record = hostRecord(target)
		val temporary = Files.createTempFile(record.toAbsolutePath().parent ?: Path.of("."), ".host-", ".tmp")
		try {
			Files.write(temporary, lookups.toSortedMap().map { (owner, lacks) -> "$owner=$lacks" }, Charsets.UTF_8)
			Files.move(temporary, record, StandardCopyOption.REPLACE_EXISTING)
		} finally {
			Files.deleteIfExists(temporary)
		}
	}

	private fun rewriteClass(bytes: ByteArray, stability: HostStability): ByteArray {
		val reader = ClassReader(bytes)
		// Replacements take and leave the stack the calls did, and remapped types stay consistent in the frames, so
		// frames and maxima stand.
		val writer = ClassWriter(0)
		var changed = false
		val calls = object : ClassVisitor(Opcodes.ASM9, writer) {
			override fun visitMethod(
				access: Int,
				name: String?,
				descriptor: String?,
				signature: String?,
				exceptions: Array<out String>?,
			): MethodVisitor = object : MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
				override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) {
					if (opcode == Opcodes.GETSTATIC && name == COMPOSE_STABILITY_FIELD && descriptor == "I" &&
						stability.lacksField(owner)
					) {
						changed = true
						super.visitIntInsn(Opcodes.BIPUSH, COMPOSE_UNSTABLE)
					} else {
						super.visitFieldInsn(opcode, owner, name, descriptor)
					}
				}

				override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
					val target = this@PluginBytecodeRewriter.calls[Call(owner, name, descriptor, opcode)]
						?: preferencesTarget(opcode, owner, name, descriptor)
					if (target == null) {
						super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
					} else {
						changed = true
						super.visitMethodInsn(Opcodes.INVOKESTATIC, target.owner, target.name, target.descriptor, false)
					}
				}
			}
		}
		val remapper = object : SimpleRemapper(types) {
			override fun map(key: String): String? = super.map(key)?.also { changed = true }
		}
		reader.accept(ClassRemapper(calls, remapper), 0)
		return if (changed) writer.toByteArray() else bytes
	}

	/**
	 * Which host classes lack `static int $stable`, looked up once each through [host], the parent of the plugin's
	 * loader, without initializing them. Any class the host defines counts, not only Cloudstream's: Compose reads the
	 * field from every Compose-compiled superclass, and a class the host defines is the one the plugin links against
	 * (its loader asks the parent first), so the plugin's own copy of a host class is never consulted. Classes the
	 * host does not define are the plugin's own and keep their reads.
	 */
	private class HostStability(private val host: ClassLoader) {
		val lookups = linkedMapOf<String, Boolean>()
		private val declarations = hashMapOf<String, Declaration?>()

		/** Whether the host defines [owner] and the JVM would find no `static int $stable` from it. */
		fun lacksField(owner: String): Boolean = lookups.getOrPut(owner) {
			declaration(owner) != null && declares(owner, mutableSetOf()) == false
		}

		/**
		 * The JVM's field resolution (JVMS §5.4.3.2) by name and descriptor, whatever the access: the class itself,
		 * then its superinterfaces, then its superclass. A field the plugin may not access, or an instance one, is
		 * still there and fails as it would on Android, never read as a constant. Null when a class on the way cannot
		 * be read: then the read is kept. Each class is examined once, as interfaces can be reached more than once.
		 */
		private fun declares(owner: String, visited: MutableSet<String>): Boolean? {
			if (!visited.add(owner)) return false
			val declaration = declaration(owner) ?: return null
			if (declaration.stable) return true
			var unknown = false
			for (parent in declaration.interfaces + listOfNotNull(declaration.superName)) {
				when (declares(parent, visited)) {
					true -> return true
					null -> unknown = true
					false -> Unit
				}
			}
			return if (unknown) null else false
		}

		private fun declaration(owner: String): Declaration? = declarations.getOrPut(owner) {
			read(owner) ?: reflect(owner)
		}

		/**
		 * The class file as the host would define it, read for its names only: reflection would resolve every
		 * field's type, and a host trimmed of one it never uses would fail there and keep a read that cannot link.
		 */
		private fun read(owner: String): Declaration? = try {
			host.getResourceAsStream("$owner.class")?.use { input ->
				var declaration: Declaration? = null
				var stable = false
				ClassReader(input).accept(object : ClassVisitor(Opcodes.ASM9) {
					override fun visit(
						version: Int,
						access: Int,
						name: String?,
						signature: String?,
						superName: String?,
						interfaces: Array<out String>?,
					) {
						declaration = Declaration(superName, interfaces?.toList().orEmpty(), false)
					}

					override fun visitField(
						access: Int,
						name: String?,
						descriptor: String?,
						signature: String?,
						value: Any?,
					): FieldVisitor? {
						if (name == COMPOSE_STABILITY_FIELD && descriptor == "I") stable = true
						return null
					}
				}, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
				declaration?.copy(stable = stable)
			}
		} catch (_: IOException) {
			null
		} catch (_: RuntimeException) {
			// A class file newer than this ASM reads, or malformed: reflection decides.
			null
		}

		/** Where the host gives no class file (a runtime image, say): the loaded class, not initialized. */
		private fun reflect(owner: String): Declaration? = try {
			val type = Class.forName(owner.replace('/', '.'), false, host)
			Declaration(
				superName = type.superclass?.let(::internalName),
				interfaces = type.interfaces.map(::internalName),
				stable = type.declaredFields.any {
					it.name == COMPOSE_STABILITY_FIELD && it.type == Int::class.javaPrimitiveType
				},
			)
		} catch (_: ClassNotFoundException) {
			null
		} catch (_: LinkageError) {
			null
		}

		private data class Declaration(val superName: String?, val interfaces: List<String>, val stable: Boolean)
	}

	private fun internalName(type: Class<*>) = type.name.replace('.', '/')

	private data class Call(val owner: String, val name: String, val descriptor: String, val opcode: Int)

	private data class Target(val owner: String, val name: String, val descriptor: String)
}
