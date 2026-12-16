package org.skepsun.kototoro.video.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.dash.DashUtil
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.dash.manifest.Descriptor
import androidx.media3.exoplayer.dash.manifest.Representation
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.source
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.util.concurrent.TimeUnit

// HlsDashServer in Yuzono's Dailymotion extractor binds to IPv4 loopback and uses UUIDv3 stream IDs.
internal class AniyomiLoopbackDashLocation private constructor(val manifest: HttpUrl, private val streamId: String) {
    fun init(trackId: String): HttpUrl? = when (trackId) {
        "video", "audio" -> manifest.newBuilder().encodedPath("/$streamId/$trackId/init").build()
        else -> null
    }

    companion object {
        private val streamPath = Regex("/([0-9a-f]{8}-[0-9a-f]{4}-3[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12})\\.mpd")

        fun parse(rawUrl: String): AniyomiLoopbackDashLocation? {
            val url = rawUrl.toHttpUrlOrNull() ?: return null
            if (url.toString() != rawUrl || url.scheme != "http" || url.host != "127.0.0.1" ||
                url.username.isNotEmpty() || url.password.isNotEmpty() || url.port !in 1024..65535 ||
                url.query != null || url.fragment != null
            ) return null
            val streamId = streamPath.matchEntire(url.encodedPath)?.groupValues?.get(1) ?: return null
            return AniyomiLoopbackDashLocation(url, streamId)
        }
    }
}

/** Preserve normal DASH parsing except for unlabelled tracks with a validated local initialization. */
@UnstableApi
internal class AniyomiLoopbackDashManifestParser(
    private val location: AniyomiLoopbackDashLocation,
    private val loadInit: (HttpUrl) -> ByteArray?,
) : DashManifestParser() {

    override fun parse(uri: Uri, inputStream: InputStream): DashManifest {
        if (uri.toString() != location.manifest.toString()) return super.parse(uri, inputStream)
        // Peek without consuming so unusually large manifests retain the normal path.
        val source = inputStream.source().buffer()
        if (source.request(MAX_MANIFEST_BYTES + 1)) return super.parse(uri, source.inputStream())
        val bytes = source.readByteArray()
        val original = super.parse(uri, bytes.inputStream())
        if (original.dynamic || original.periodCount != 1) return original
        val sets = original.getPeriod(0).adaptationSets
        if (sets.size !in 1..2) return original

        val unresolved = LinkedHashMap<String, Pair<Representation, HttpUrl>>()
        val seenIds = HashSet<String>()
        for (set in sets) {
            val rep = set.representations.singleOrNull() ?: return original
            val id = rep.format.id ?: return original
            val initUrl = location.init(id) ?: return original
            if (!seenIds.add(id) || rep.format.containerMimeType != "$id/mp4" ||
                rep.format.drmInitData != null || rep.format.cryptoType != C.CRYPTO_TYPE_NONE
            ) return original
            if (rep.format.sampleMimeType != null) continue
            if (!rep.format.codecs.isNullOrEmpty()) return original
            val base = rep.baseUrls.singleOrNull()?.url ?: return original
            val init = rep.initializationUri ?: return original
            if (base != location.manifest.toString() || init.start != 0L || init.length != C.LENGTH_UNSET.toLong() ||
                init.resolveUriString(base) != initUrl.toString()
            ) return original
            unresolved[id] = rep to initUrl
        }
        if (unresolved.isEmpty()) return original
        val formats = LinkedHashMap<String, Format>()
        for ((id, target) in unresolved) {
            val trackType = if (id == "video") C.TRACK_TYPE_VIDEO else C.TRACK_TYPE_AUDIO
            val (representation, initUrl) = target
            val initBytes = loadInit(initUrl)?.takeIf { it.isNotEmpty() && it.size <= MAX_INIT_BYTES } ?: return original
            val sample = readSampleFormat(initBytes, trackType, representation) ?: return original
            if (MimeTypes.getTrackType(sample.sampleMimeType) != trackType ||
                sample.drmInitData != null || sample.cryptoType != C.CRYPTO_TYPE_NONE
            ) return original
            formats[id] = sample
        }
        return ParserWithSampleFormats(formats).parse(uri, bytes.inputStream())
    }

    private fun readSampleFormat(bytes: ByteArray, trackType: Int, representation: Representation): Format? =
        try {
            DashUtil.loadSampleFormat(ByteArrayDataSource(bytes), trackType, representation)
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        } catch (_: NullPointerException) {
            // DashUtil checks that the extractor found an initialization format.
            null
        }

    private class ParserWithSampleFormats(private val formats: Map<String, Format>) : DashManifestParser() {
        override fun buildFormat(
            id: String?,
            containerMimeType: String?,
            width: Int,
            height: Int,
            frameRate: Float,
            audioChannels: Int,
            audioSamplingRate: Int,
            bitrate: Int,
            language: String?,
            roleDescriptors: MutableList<Descriptor>,
            accessibilityDescriptors: MutableList<Descriptor>,
            codecs: String?,
            supplementalCodecs: String?,
            supplementalProfiles: String?,
            essentialProperties: MutableList<Descriptor>,
            supplementalProperties: MutableList<Descriptor>,
        ): Format {
            val original = super.buildFormat(
                id, containerMimeType, width, height, frameRate, audioChannels, audioSamplingRate,
                bitrate, language, roleDescriptors, accessibilityDescriptors, codecs,
                supplementalCodecs, supplementalProfiles, essentialProperties, supplementalProperties,
            )
            val sample = formats[id] ?: return original
            if (original.sampleMimeType != null) return original
            return original.buildUpon()
                .setSampleMimeType(sample.sampleMimeType)
                .setCodecs(sample.codecs)
                .setWidth(if (width == Format.NO_VALUE) sample.width else width)
                .setHeight(if (height == Format.NO_VALUE) sample.height else height)
                .setFrameRate(if (frameRate == Format.NO_VALUE.toFloat()) sample.frameRate else frameRate)
                .setChannelCount(if (audioChannels == Format.NO_VALUE) sample.channelCount else audioChannels)
                .setSampleRate(if (audioSamplingRate == Format.NO_VALUE) sample.sampleRate else audioSamplingRate)
                .build()
        }
    }

    companion object {
        private const val MAX_MANIFEST_BYTES = 512L * 1024
        private const val MAX_INIT_BYTES = 512 * 1024

        fun create(location: AniyomiLoopbackDashLocation): AniyomiLoopbackDashManifestParser {
            // A new direct client ensures no proxy, application interceptors or redirection can
            // widen the target. The local producer needs no credentials or plugin headers.
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(3, TimeUnit.SECONDS)
                .build()
            return AniyomiLoopbackDashManifestParser(location) { url ->
                val request = Request.Builder().url(url)
                    .header("Accept", "video/mp4, audio/mp4, application/octet-stream")
                    .header("Accept-Encoding", "identity")
                    .build()
                try {
                    client.newCall(request).execute().use { response ->
                        if (response.code != 200) return@use null
                        val body = response.body ?: return@use null
                        if (body.contentLength() > MAX_INIT_BYTES) return@use null
                        val bytes = body.source()
                        if (bytes.request(MAX_INIT_BYTES.toLong() + 1)) null else bytes.readByteArray()
                    }
                } catch (e: IOException) {
                    if (Thread.currentThread().isInterrupted) throw e
                    null
                }
            }
        }
    }
}
