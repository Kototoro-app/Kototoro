package org.skepsun.kototoro.source.host

import org.w3c.dom.Element
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.nio.file.Path
import java.util.jar.JarFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** What an IReader extension's manifest declares (Android's `IReaderExtensionLoader` reads the same keys). */
data class IReaderJarMetadata(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val displayName: String,
    /** Fully qualified; a leading dot in the manifest is resolved against [packageName] as on Android. */
    val sourceClass: String,
    val isNsfw: Boolean,
) {
    /** Android's `IReaderExtensionLoader`: the leading dotted component of `versionName`, defaulting to 2. */
    val libVersion: Double get() = versionName.substringBefore('.').toDoubleOrNull() ?: LIB_VERSION_MAX

    /** Kototoro implements IReader's source-api 2.x; other library majors cannot be loaded. */
    val isCompatible: Boolean get() = libVersion in LIB_VERSION_MIN..LIB_VERSION_MAX

    companion object {
        const val LIB_VERSION_MIN = 2.0
        const val LIB_VERSION_MAX = 2.0
    }
}

/**
 * Reads the text manifest dex-convert writes into converted IReader JARs. Data only: no extension class is loaded.
 * Null when the archive is not an IReader extension (no `ireader` uses-feature), so callers can try other ecosystems.
 */
object IReaderJarInspector {
    const val ECOSYSTEM = "IREADER"
    private const val FEATURE = "ireader"
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
    private val PACKAGE = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private val CLASS = Regex("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+")

    fun inspect(path: Path): IReaderJarMetadata? {
        val bytes = try {
            JarFile(path.toFile()).use { jar ->
                val entry = jar.getJarEntry("AndroidManifest.xml") ?: return null
                jar.getInputStream(entry).use { it.readNBytes(MAX_MANIFEST_BYTES + 1) }
            }
        } catch (error: Exception) {
            throw SourceJarException(SourceJarFailure.INVALID_ARCHIVE, error)
        }
        if (bytes.size > MAX_MANIFEST_BYTES || bytes.firstOrNull() != '<'.code.toByte()) return null
        val root = try {
            parse(bytes)
        } catch (error: Exception) {
            throw SourceJarException(SourceJarFailure.INVALID_MANIFEST, error)
        }
        val features = root.getElementsByTagName("uses-feature")
        if ((0 until features.length).none { (features.item(it) as Element).getAttributeNS(ANDROID, "name") == FEATURE }) {
            return null
        }
        try {
            val packageName = root.getAttribute("package").also { require(it.matches(PACKAGE)) }
            val application = root.getElementsByTagName("application").item(0) as Element
            val metaData = application.getElementsByTagName("meta-data")
            val values = (0 until metaData.length).associate { index ->
                val element = metaData.item(index) as Element
                element.getAttributeNS(ANDROID, "name") to element.getAttributeNS(ANDROID, "value")
            }
            val declared = values["source.class"]?.trim().orEmpty()
            require(declared.isNotEmpty())
            val sourceClass = if (declared.startsWith('.')) packageName + declared else declared
            require(sourceClass.matches(CLASS))
            val versionName = root.getAttributeNS(ANDROID, "versionName").ifBlank { "1.0" }
            val label = application.getAttributeNS(ANDROID, "label").removePrefix("IReader: ").trim()
            return IReaderJarMetadata(
                packageName = packageName,
                versionCode = root.getAttributeNS(ANDROID, "versionCode").toLong().also { require(it >= 0) },
                versionName = versionName,
                displayName = label.takeUnless { it.isEmpty() || it.startsWith('@') } ?: packageName,
                sourceClass = sourceClass,
                // Android reads the flag as an int (`getInt("source.nsfw") == 1`); boolean manifests say "true".
                isNsfw = values["source.nsfw"]?.trim().let { it == "1" || it.equals("true", ignoreCase = true) },
            )
        } catch (error: Exception) {
            throw SourceJarException(SourceJarFailure.INVALID_MANIFEST, error)
        }
    }

    private fun parse(bytes: ByteArray): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        }
        val builder = factory.newDocumentBuilder().apply {
            setErrorHandler(object : DefaultHandler() {
                override fun error(error: SAXParseException) = throw error
                override fun fatalError(error: SAXParseException) = throw error
            })
        }
        return bytes.inputStream().use { builder.parse(it) }.documentElement.also { require(it.tagName == "manifest") }
    }
}
