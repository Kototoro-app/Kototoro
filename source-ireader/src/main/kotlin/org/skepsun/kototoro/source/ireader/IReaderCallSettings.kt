package org.skepsun.kototoro.source.ireader

import io.ktor.client.plugins.api.createClientPlugin
import okhttp3.Request
import org.skepsun.kototoro.core.source.SourceSite
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * The User-Agent and address the user chose for the source a runtime call runs. Every extension shares one HTTP
 * client, so the call carries them in its coroutine context and [Plugin] tags its requests with [token], which the
 * client's interceptor resolves (and always removes).
 */
internal class IReaderCallSettings(val userAgent: String?, val site: SourceSite?) : AbstractCoroutineContextElement(Key) {
    private val token = next.incrementAndGet().toString()

    suspend fun <T> use(block: suspend () -> T): T {
        active[token] = this
        try { return block() } finally { active.remove(token) }
    }

    companion object Key : CoroutineContext.Key<IReaderCallSettings> {
        const val HEADER = "X-Kototoro-Call"
        private val next = AtomicLong()
        private val active = ConcurrentHashMap<String, IReaderCallSettings>()

        fun of(request: Request): IReaderCallSettings? = request.header(HEADER)?.let(active::get)

        val Plugin = createClientPlugin("KototoroCallSettings") {
            onRequest { request, _ -> coroutineContext[Key]?.let { request.headers[HEADER] = it.token } }
        }
    }
}
