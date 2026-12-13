package org.skepsun.kototoro.extensions.repo

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ExtensionRepositoryDetectionTest {
    private fun detect(body: String) = detectRepositoryKind(body.encodeToByteArray(), false)

    @Test
    fun legacyArraysAndV2ResourcesUseArtifactFieldsNotDisplayNames() {
        assertEquals("JAR", detect("""[{"pkg":"org.example.parsers","apk":"parser.jar","sources":[{"runtimeKey":"N"}]}]"""))
        assertEquals("MIHON", detect("""[{"name":"aniyomi.jar","pkg":"eu.kanade.tachiyomi.extension.en.a","apk":"a.apk"}]"""))
        assertEquals("ANIYOMI", detect("""{"extensionList":{"extensions":[{"packageName":"eu.kanade.tachiyomi.animeextension.en.a","resources":{"apkUrl":"a.apk","jarUrl":"a.jar"}}]}}"""))
        assertEquals("TSUNDOKU", detect("""[{"pkg":"eu.kanade.tachiyomi.extension.en.a","apk":"tsundoku-en.a.apk"}]"""))
        assertEquals("TSUNDOKU", detect("""[{"pkg":"eu.kanade.tachiyomi.novelextension.en.a","apk":"tachiyomi-en.a.apk"}]"""))
        assertEquals("CLOUDSTREAM", detect("""{"pluginLists":["https://example.org/plugins.json"]}"""))
        assertEquals("LNREADER", detect("""[{"id":"a","site":"https://example.org","url":"a.js"}]"""))
    }

    @Test
    fun ambiguousConflictingOrEmptyIndexesNeverDefaultToMihon() {
        for (body in listOf(
            "[]", """{"packages":[]}""", """[{"pkg":"sample","apk":"a.apk"}]""",
            """[{"pkg":"eu.kanade.tachiyomi.animeextension.en.a","apk":"tsundoku-a.apk"}]""",
            """[{"apk":"a.jar"},{"apk":"aniyomi-en.b.apk"}]""",
            """{"extensions":[{"packageName":"eu.kanade.tachiyomi.extension.en.a","resources":{"apkUrl":"a.apk","jarUrl":"a.jar"}}]}""",
            """{"sites":[{"key":"a","api":"b"}],"packages":[{"url":"a.jar"}]}""",
            """{"name":"aniyomi","description":"not a plugin.jar"}""",
        )) assertNull(detect(body), body)
    }

    @Test
    fun handlesBothAniyomiWireShapes() {
        for (file in listOf("aniyomi-index.protobuf", "aniyomi-extensions.protobuf")) {
            val bytes = requireNotNull(javaClass.getResourceAsStream("/fixtures/$file")).use { it.readBytes() }
            assertEquals("ANIYOMI", detectRepositoryKind(bytes, true))
        }
    }

    @Test
    fun probeBudgetsAlsoCoverInflationAndNestedCompression() {
        fun gzip(bytes: ByteArray) = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(bytes) }
        }.toByteArray()
        assertNull(repositoryProbePayload(ByteArray(MAX_REPOSITORY_PROBE_BYTES + 1)))
        assertNull(repositoryProbePayload(gzip(ByteArray(16 * 1024 * 1024 + 1))))
        assertNull(repositoryProbePayload(gzip(gzip("[]".encodeToByteArray()))))
        assertNull(repositoryProbePayload(byteArrayOf(0x1f, 0x8b.toByte())))
        assertNull(detectRepositoryKind("<html>404</html>".encodeToByteArray(), true))
    }
}
