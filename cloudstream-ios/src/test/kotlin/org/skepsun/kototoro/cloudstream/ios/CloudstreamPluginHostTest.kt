package org.skepsun.kototoro.cloudstream.ios

import com.lagradost.cloudstream3.APIHolder
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceHostPluginKey
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Updating a loaded Cloudstream plugin: the running version serves until its replacement loaded and was recorded. */
class CloudstreamPluginHostTest {
    @TempDir
    lateinit var directory: Path

    private fun fixtureDex(): ByteArray {
        val fixture = System.getProperty("kototoro.cloudstream.fixture.cs3")?.let(Path::of)
        assumeTrue(fixture != null && Files.isRegularFile(fixture), "Android SDK with d8 is required to build the fixture plugin")
        return ZipFile(fixture!!.toFile()).use { zip -> zip.getInputStream(zip.getEntry("classes.dex")).readBytes() }
    }

    /** A `.cs3` of the fixture's classes whose manifest names [pluginClass]; [build] makes each archive's hash unique. */
    private fun archive(file: String, dex: ByteArray, pluginClass: String, build: String): SourceHostPlugin {
        val path = directory.resolve(file)
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("""{"requiresResources":false,"version":1,"pluginClassName":"$pluginClass","name":"FixtureRepo"}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("classes.dex")); zip.write(dex); zip.closeEntry()
            zip.putNextEntry(ZipEntry("build.txt")); zip.write(build.toByteArray()); zip.closeEntry()
        }
        return SourceHostPlugin(path.toString(), "FixtureRepo", MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)).joinToString("") { "%02x".format(it) }, 1)
    }

    private fun providers() = synchronized(APIHolder.allProviders) { APIHolder.allProviders.count { it.name == "Fixture Stream" } }

    @Test
    fun `a failed update keeps the running version`() {
        val dex = fixtureDex()
        val host = CloudstreamPluginHost(directory.resolve("cache"), null, OkHttpClient(), null)
        try {
            val first = archive("first.cs3", dex, "fixture.cloudstream.BareFixturePlugin", "1")
            host.update(listOf(first))
            val name = host.sources().getValue(SourceHostPluginKey("CLOUDSTREAM", "FixtureRepo")).single().name
            assertTrue(host.owns(name))

            // The new version converts but its plugin class is missing: the old one keeps serving.
            val broken = archive("broken.cs3", dex, "fixture.cloudstream.Missing", "2")
            assertThrows(IOException::class.java) { host.update(listOf(broken)) }
            assertTrue(host.owns(name))
            assertFalse(host.differs(listOf(first)))

            // The new version loads, but its install record cannot be written: it goes, the old one stays.
            val second = archive("second.cs3", dex, "fixture.cloudstream.BareFixturePlugin", "3")
            assertThrows(IllegalStateException::class.java) { host.update(listOf(second)) { error("record not written") } }
            assertTrue(host.owns(name))
            assertFalse(host.differs(listOf(first)))
            assertEquals(1, providers())

            // A good update replaces it in one step, leaving one provider.
            host.update(listOf(second))
            assertFalse(host.differs(listOf(second)))
            assertTrue(host.owns(name))
            assertEquals(1, providers())
        } finally {
            host.close()
        }
        assertEquals(0, providers())
    }
}
