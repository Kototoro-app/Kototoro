package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.core.source.SourceSite
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * One loaded plugin in a fresh JavaScript context (Android creates one per operation too): the environment of
 * Android's `LNReaderEngine` plus the calls of its `LNReaderPluginBridge`. Asynchronous plugin calls run until the
 * call's result variable is set; each `fetch` the plugin awaits is performed on the platform's HTTP and settled
 * from here, so engines need no event loop of their own.
 */
class LNReaderPluginContext private constructor(
    private val engine: LNReaderJsEngine,
    private val pluginId: String,
    private val fetch: LNReaderFetch,
    private val userAgent: String?,
    private val timeoutMillis: Long,
    private val log: (level: String, message: String) -> Unit,
    private val resourceBudget: LNReaderResourceBudget?,
) {
    private var chapterPageCall = 0L
    private var catalogueFetchObservation: LNReaderCatalogueFetchObservation? = null
    private val sanitizedId = pluginId.replace(Regex("[^a-zA-Z0-9_]"), "_")
    /**
     * Runs the fetches the plugin started. A failure in one is reported, never rethrown: an uncaught exception there
     * would reach the platform's handler (on iOS, it ends the app).
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
        log("error", "LNReader fetch failed for $pluginId: $error")
    })
    /**
     * Finished fetches (`id` to response JSON), handed to JavaScript one at a time by [run]. Delivered with `trySend`:
     * a fetch that ends after [close] (its platform call ignoring cancellation, or racing the close on another
     * thread) finds the channel closed, and its result is simply dropped.
     */
    private val completions = Channel<Pair<String, String>>(if (resourceBudget != null) 2 else Channel.UNLIMITED)
    /** Touched only by the coroutine running [run] and by JavaScript it is evaluating, never concurrently. */
    private val responses = HashMap<String, String>()

    /** The URL and User-Agent of the request that met a browser challenge, if one did. */
    val challengedRequest: Pair<String, String?>? get() = fetch.challengedRequest

    private fun startFetch(id: String, url: String, init: String?, bodyBase64: String?) {
        try {
            resourceBudget?.beginRequest(id, url.length.toLong() + (init?.length ?: 0) + (bodyBase64?.length ?: 0))
        } catch (_: LNReaderResourceLimitException) {
            // The host owns the latched failure. No extra coroutine or response is admitted.
            return
        }
        // Capture at the native binding, before the asynchronous HTTP coroutine is scheduled.
        val observation = catalogueFetchObservation
        scope.launch { completions.trySend(id to fetch.fetch(url, init, bodyBase64, observation)) }
    }

    private fun takeResponse(id: String): String? = responses.remove(id)?.also { resourceBudget?.consumed(id) }

    private fun startWebviewFetch(web: LNReaderWebView, id: String, url: String, options: String?) {
        try {
            resourceBudget?.beginRequest(id, url.length.toLong() + (options?.length ?: 0))
        } catch (_: LNReaderResourceLimitException) {
            return
        }
        scope.launch {
            val parsed = options?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            fun number(name: String) = (parsed?.get(name) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
            val html = try {
                if (!LNReaderFetch.isValidUrl(url)) null else web.render(
                    url,
                    (parsed?.get("waitForSelector") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                    (number("timeoutMs") ?: 15_000L).coerceIn(1_000L, 25_000L),
                    (number("settleMs") ?: 0L).coerceIn(0L, 5_000L),
                    userAgent,
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            val result = try {
                // Production real Cheerio is currently Android only, where no webview is injected.
                // A bounded test/other host must still account for rendered HTML and the envelope.
                if (html != null) resourceBudget?.acceptResponse(html.length.toLong() * 2)
                buildJsonObject {
                    put("ok", !html.isNullOrEmpty())
                    put("html", html.orEmpty())
                }.toString().also { resourceBudget?.checkEnvelope(it.length) }
            } catch (_: LNReaderResourceLimitException) {
                """{"ok":false,"html":""}"""
            }
            completions.trySend(id to result)
        }
    }

    fun close() {
        scope.cancel()
        completions.close()
        engine.close()
    }

    /** Admitted Android contexts must not release their reservation before fetch jobs and native evaluation stop. */
    suspend fun closeAndJoin() = withContext(NonCancellable) {
        scope.coroutineContext[Job]?.cancelAndJoin()
        completions.close()
        responses.clear()
        engine.close()
    }

    // ==================== Plugin calls ====================

    suspend fun popularNovels(
        page: Int,
        selectedFilters: Map<String, String>? = null,
        showLatestNovels: Boolean = false,
    ): List<LNReaderNovelItem> {
        val resultVar = "__popularResult_$sanitizedId"
        val overrides = selectedFilters.orEmpty().entries.joinToString("\n") { (k, v) ->
            "if(defaultFilters['${escapeForJs(k)}']) defaultFilters['${escapeForJs(k)}'].value = '${escapeForJs(v)}';"
        }
        val script = asyncCall(resultVar, """
            if (typeof plugin.popularNovels !== 'function') throw new Error('popularNovels not found');
            var defaultFilters = {};
            if (plugin.filters) {
                for (var key in plugin.filters) {
                    if (plugin.filters[key]) {
                        defaultFilters[key] = JSON.parse(JSON.stringify(plugin.filters[key]));
                    } else {
                        defaultFilters[key] = { value: '' };
                    }
                }
            }
            $overrides
            var result = await plugin.popularNovels($page, { showLatestNovels: $showLatestNovels, filters: defaultFilters });
            return JSON.stringify(globalThis.__lnWithPublicUrl(plugin, result || []));
        """)
        return parseNovelList(run(script, resultVar, "popularNovels"))
    }

    suspend fun searchNovels(query: String, page: Int): List<LNReaderNovelItem> {
        val resultVar = "__searchResult_$sanitizedId"
        val script = asyncCall(resultVar, """
            if (typeof plugin.searchNovels !== 'function') throw new Error('searchNovels not found');
            var result = await plugin.searchNovels('${escapeForJs(query)}', $page);
            return JSON.stringify(globalThis.__lnWithPublicUrl(plugin, result || []));
        """)
        return parseNovelList(run(script, resultVar, "searchNovels"))
    }

    suspend fun parseNovel(novelPath: String): LNReaderNovelDetails = observeCatalogue { observation ->
        val resultVar = "__parseNovelResult_$sanitizedId"
        val path = escapeForJs(novelPath)
        val script = asyncCall(resultVar, """
            if (typeof plugin.parseNovel !== 'function') throw new Error('parseNovel not found');
            var result = await plugin.parseNovel('$path');
            if (result && typeof result === 'object') {
                var pu = globalThis.__lnPublicUrl(plugin, result.path || '$path', true);
                if (pu) result.publicUrl = pu;
            }
            return JSON.stringify(result);
        """)
        val details = parseNovelDetails(run(script, resultVar, "parseNovel", default = "null", failOnRateLimit = true))
        if (details.chapters.isEmpty() && details.totalPages == 0) {
            observation.failure?.let { throw LNReaderChapterCatalogueException("Empty LNReader catalogue after fetch failure", it) }
        }
        details
    }

    suspend fun parsePage(novelPath: String, page: String): List<LNReaderChapter> = observeCatalogue { observation ->
        val resultVar = "__parsePageResult_${sanitizedId}_${++chapterPageCall}"
        val script = asyncCall(resultVar, """
            if (typeof plugin.parsePage !== 'function') throw new Error('parsePage not found');
            var res = await plugin.parsePage(${jsString(novelPath)}, ${jsString(page)});
            return JSON.stringify(res);
        """)
        val text = run(script, resultVar, "parsePage", default = "null", failOnRateLimit = true)
        val element = runCatching { json.parseToJsonElement(text) }.getOrElse {
            throw LNReaderChapterCatalogueException("Invalid LNReader chapter page JSON", it)
        }
        val chapters = parseChapterArray(if (element is JsonObject) element["chapters"] else element)
        // Some plugins deliberately hide locked chapters, so [] is valid in itself. An empty list
        // following an actual failed fetch is not a verified empty page. A nonempty fallback is valid.
        if (chapters.isEmpty()) observation.failure?.let { throw it }
        chapters
    }

    private suspend fun <T> observeCatalogue(block: suspend (LNReaderCatalogueFetchObservation) -> T): T {
        check(catalogueFetchObservation == null) { "Concurrent LNReader catalogue call" }
        val observation = LNReaderCatalogueFetchObservation()
        catalogueFetchObservation = observation
        try {
            return block(observation)
        } finally {
            catalogueFetchObservation = null
        }
    }

    suspend fun parseChapter(chapterPath: String): String {
        val resultVar = "__parseChapterResult_$sanitizedId"
        val script = asyncCall(resultVar, """
            if (typeof plugin.parseChapter !== 'function') throw new Error('parseChapter not found');
            var result = await plugin.parseChapter('${escapeForJs(chapterPath)}');
            if (typeof result === 'string') return result;
            if (result && result.chapterText) return result.chapterText;
            if (result && result.text) return result.text;
            return JSON.stringify(result || '');
        """)
        return run(script, resultVar, "parseChapter", default = "")
    }

    /**
     * The plugin's web URL for [path] via its `resolveUrl(path, isNovel)` when declared,
     * or null if the plugin does not declare one or returns a non-HTTP string.
     */
    suspend fun resolveUrl(path: String, isNovel: Boolean = false): String? {
        val escapedPath = escapeForJs(path)
        val text = readDeclaration("<resolveUrl>") {
            """
                (function() {
                    try {
                        var plugin = globalThis.__plugin_$sanitizedId;
                        var url = plugin ? globalThis.__lnPublicUrl(plugin, '$escapedPath', $isNovel) : null;
                        return JSON.stringify({ success: true, data: url || null });
                    } catch (e) {
                        return JSON.stringify({ success: true, data: null });
                    }
                })();
            """.trimIndent()
        } ?: return null
        return runCatching {
            val obj = json.parseToJsonElement(text).jsonObject
            obj["data"].asStringOrNull()?.takeIf { it.startsWith("http", ignoreCase = true) }
        }.getOrNull()
    }

    /** The plugin's exported `filters`, read statically. */
    suspend fun getFilters(): List<LNReaderFilter> {
        val text = readDeclaration("<getFilters>") {
            """
                (function() {
                    try {
                        var plugin = globalThis.__plugin_$sanitizedId;
                        if (!plugin || !plugin.filters) return JSON.stringify({ success: true, data: [] });
                        var result = [];
                        for (var key in plugin.filters) {
                            var filterObj = plugin.filters[key];
                            if (!filterObj || typeof filterObj !== 'object') continue;
                            var opts = [];
                            if (Array.isArray(filterObj.options)) {
                                opts = filterObj.options.map(function(o) {
                                    return { label: String(o.label||''), value: String(o.value||'') };
                                });
                            }
                            result.push({ key: String(key), label: String(filterObj.label || key),
                                type: String(filterObj.type || 'picker'), options: opts });
                        }
                        return JSON.stringify({ success: true, data: result });
                    } catch (e) {
                        return JSON.stringify({ success: false, error: String(e) });
                    }
                })();
            """.trimIndent()
        } ?: return emptyList()
        return runCatching {
            val obj = json.parseToJsonElement(text).jsonObject
            if (obj["success"]?.jsonPrimitive?.booleanOrNull != true) return emptyList()
            (obj["data"] as? JsonArray).orEmpty().mapNotNull { element ->
                val f = element.jsonObject
                val key = f["key"].asStringOrNull() ?: return@mapNotNull null
                LNReaderFilter(
                    key = key,
                    label = f["label"].asStringOrNull() ?: key,
                    type = f["type"].asStringOrNull() ?: "picker",
                    options = (f["options"] as? JsonArray).orEmpty().mapNotNull { option ->
                        val o = option.jsonObject
                        LNReaderFilterOption(o["label"].asStringOrNull() ?: return@mapNotNull null, o["value"].asStringOrNull().orEmpty())
                    },
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * The plugin's `pluginSettings` declaration (user-editable options such as host, e-mail or password). Plugins read
     * the values back through `@libs/storage` under the setting's key, so only the declaration is extracted here.
     */
    suspend fun getPluginSettings(): List<LNReaderPluginSetting> {
        val script = """
            (function() {
                try {
                    var plugin = globalThis.__plugin_$sanitizedId;
                    if (!plugin || !plugin.pluginSettings || typeof plugin.pluginSettings !== 'object') return JSON.stringify([]);
                    var result = [];
                    for (var key in plugin.pluginSettings) {
                        var s = plugin.pluginSettings[key];
                        if (!s || typeof s !== 'object') continue;
                        result.push({
                            key: String(key),
                            label: String(s.label || key),
                            type: String(s.type || 'Text'),
                            value: s.value === undefined ? null : s.value,
                            options: Array.isArray(s.options) ? s.options.map(function(o) {
                                return { label: String(o.label || ''), value: String(o.value || '') };
                            }) : []
                        });
                    }
                    return JSON.stringify(result);
                } catch (e) {
                    return JSON.stringify([]);
                }
            })();
        """.trimIndent()
        val text = readDeclaration("<getPluginSettings>") { script } ?: return emptyList()
        return runCatching {
            json.parseToJsonElement(text).jsonArray.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val key = obj["key"].asStringOrNull() ?: return@mapNotNull null
                LNReaderPluginSetting(
                    key = key,
                    label = obj["label"].asStringOrNull() ?: key,
                    type = obj["type"].asStringOrNull() ?: "Text",
                    defaultValue = obj["value"] ?: JsonNull,
                    options = (obj["options"] as? JsonArray)?.mapNotNull { o ->
                        val oo = o as? JsonObject ?: return@mapNotNull null
                        LNReaderFilterOption(oo["label"].asStringOrNull() ?: return@mapNotNull null, oo["value"].asStringOrNull().orEmpty())
                    }.orEmpty(),
                )
            }
        }.getOrDefault(emptyList())
    }

    /** The plugin's `imageRequestInit.headers`, with LNReader's lenient `referrer` spelling mapped to `Referer`. */
    suspend fun getImageRequestHeaders(): Map<String, String> {
        val text = readDeclaration("<getImageHeaders>") {
            "(function() { return JSON.stringify(globalThis.__lnImageHeaders(globalThis.__plugin_$sanitizedId)); })()"
        } ?: return emptyMap()
        return runCatching {
            val headers = json.parseToJsonElement(text).jsonObject
                .mapNotNull { (k, v) -> v.asStringOrNull()?.let { k to it } }
                .toMap(LinkedHashMap())
            val referrer = headers.keys.firstOrNull { it.equals("referrer", ignoreCase = true) }
            if (referrer != null) {
                val value = headers.remove(referrer)
                if (value != null && headers.keys.none { it.equals("Referer", ignoreCase = true) }) headers["Referer"] = value
            }
            headers.toMap()
        }.getOrDefault(emptyMap())
    }

    private suspend fun evaluateGuarded(script: String, fileName: String): String? {
        resourceBudget?.throwIfFailed()
        try {
            return engine.evaluate(script, fileName).also {
                resourceBudget?.throwIfFailed()
                if (it != null) resourceBudget?.checkEnvelope(it.length)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            LNReaderResourceLimitException.find(error)?.let { throw resourceBudget?.fail(it) ?: it }
            resourceBudget?.throwIfFailed()
            throw error
        }
    }

    // ==================== Driver ====================

    /**
     * Reads one of the plugin's declarations (`filters`, `pluginSettings`, `imageRequestInit`) with the same time limit
     * as a plugin call: they may be getters running plugin code. A script error reads as nothing (null), as before;
     * running out of time fails, since the engine is then given up ([LNReaderJsEngine] cannot interrupt a script).
     */
    private suspend fun readDeclaration(fileName: String, script: () -> String): String? {
        val result = try {
            withTimeoutOrNull(timeoutMillis) { Result.success(evaluateGuarded(script(), fileName)) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        } ?: run {
            val message = "$fileName timed out after ${timeoutMillis / 1000} s"
            resourceBudget?.let { throw it.fail(LNReaderResourceLimitException(message)) }
            throw LNReaderJsException(message)
        }
        resourceBudget?.throwIfFailed()
        return result.getOrNull()
    }

    /** An async IIFE that stores `{success, data}` or `{success: false, error}` in [resultVar]. */
    /** Runs [script] synchronously in the plugin's context (diagnostics and tests); its completion value as text. */
    suspend fun evaluate(script: String): String? = evaluateGuarded(script, "<script>")

    /**
     * Runs [body] as the body of an async function in the plugin's context, with `plugin` bound and its fetches
     * driven like a plugin call's; returns the function's result (JSON-stringify objects yourself).
     */
    suspend fun runScript(body: String): String {
        val resultVar = "__scriptResult_$sanitizedId"
        return run(asyncCall(resultVar, body), resultVar, "script", default = "")
    }

    private fun asyncCall(resultVar: String, body: String): String = """
        (async function() {
            try {
                var plugin = globalThis.__plugin_$sanitizedId;
                if (!plugin) throw new Error('Plugin not found');
                var __data = await (async function() {
                    $body
                })();
                globalThis.$resultVar = { success: true, data: __data };
            } catch (error) {
                globalThis.$resultVar = {
                    success: false,
                    error: (function() {
                        if (error === null) return 'Plugin rejected with null';
                        if (error === undefined) return 'Plugin rejected with undefined';
                        var message = error && error.message ? String(error.message) : String(error);
                        return message + (error && error.stack ? "\n" + error.stack : "");
                    })()
                };
            }
        })();
        undefined;
    """.trimIndent()

    private suspend fun run(
        script: String, resultVar: String, methodName: String, default: String = "[]", failOnRateLimit: Boolean = false,
    ): String {
        val text = try {
            evaluateUntilSettled(script, resultVar, methodName)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // A challenge met by a fetch of this call is the real failure, even when the script then threw.
            fetch.pendingFatal?.let { throw it }
            if (failOnRateLimit) catalogueFetchObservation?.rateLimit?.let { throw it }
            throw error
        }
        fetch.pendingFatal?.let { throw it }
        if (failOnRateLimit) catalogueFetchObservation?.rateLimit?.let { throw it }
        if (text == null) {
            val message = "$methodName timed out after ${timeoutMillis / 1000} s"
            resourceBudget?.let { throw it.fail(LNReaderResourceLimitException(message)) }
            // Retrying a still-running JS call in the same context could mix its late fetches
            // into the next chapter page. Fail the catalogue and close this context instead.
            if (failOnRateLimit) throw LNReaderChapterCatalogueException(message)
            throw LNReaderJsException(message)
        }
        val obj = json.parseToJsonElement(text).jsonObject
        if (obj["success"]?.jsonPrimitive?.booleanOrNull == true) {
            val data = obj["data"]
            return if (data == null || data is JsonNull) default else data.asStringOrNull() ?: data.toString()
        }
        val error = obj["error"].asStringOrNull() ?: "Unknown error"
        throw LNReaderJsException("$methodName failed: $error")
    }

    /** Runs [script] and settles its fetches until it stores [resultVar]; null when [timeoutMillis] ran out. */
    private suspend fun evaluateUntilSettled(script: String, resultVar: String, methodName: String): String? =
        withTimeoutOrNull(timeoutMillis) {
            evaluateGuarded(script, "<$methodName>")
            val outputGuard = resourceBudget?.let {
                "if (out.length > ${it.maxEnvelopeChars}) { __lnCheerioResourceFailure('result'); throw new Error('LNReader result budget exceeded'); } "
            }.orEmpty()
            // Check inside the bounded guest before transferring the potentially large JSON result to the host.
            val check = "(function() { var r = globalThis.$resultVar; if (!r) return null; " +
                "var out = JSON.stringify(r); delete globalThis.$resultVar; " + outputGuard + "return out; })()"
            var result = evaluateGuarded(check, "<check>")
            while (result == null) {
                resourceBudget?.throwIfFailed()
                val (id, response) = completions.receive()
                resourceBudget?.throwIfFailed()
                responses[id] = response
                evaluateGuarded("globalThis.__lnFetchSettle(${jsString(id)}); undefined;", "<fetch-settle>")
                result = evaluateGuarded(check, "<check>")
            }
            result
        }

    private fun parseChapterItem(element: JsonElement): LNReaderChapter? {
        val ch = element as? JsonObject ?: return null
        val name = ch["name"].asStringOrNull() ?: return null
        val path = ch["path"].asStringOrNull() ?: ch["url"].asStringOrNull() ?: return null
        val number = ch["chapterNumber"].asStringOrNull() ?: (ch["chapterNumber"] as? JsonPrimitive)?.intOrNull?.toString()
        if (path.isBlank()) return null
        return LNReaderChapter(name, path, ch["releaseTime"].asStringOrNull(), number, ch["page"].asStringOrNull())
    }

    private fun parseNovelList(text: String): List<LNReaderNovelItem> = runCatching {
        json.parseToJsonElement(text).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj["name"].asStringOrNull() ?: return@mapNotNull null
            val path = obj["path"].asStringOrNull() ?: obj["url"].asStringOrNull() ?: return@mapNotNull null
            LNReaderNovelItem(name, path, obj["cover"].asStringOrNull().orEmpty(),
                obj["publicUrl"].asStringOrNull()?.takeIf { it.isNotBlank() })
        }
    }.getOrDefault(emptyList())

    private fun parseChapterArray(element: JsonElement?): List<LNReaderChapter> {
        val array = element as? JsonArray
            ?: throw LNReaderChapterCatalogueException("LNReader chapter catalogue is not an array")
        if (array.size > MAX_CHAPTER_ITEMS) {
            throw LNReaderChapterCatalogueException("LNReader chapter page exceeds the $MAX_CHAPTER_ITEMS item limit")
        }
        return array.map { item ->
            parseChapterItem(item) ?: throw LNReaderChapterCatalogueException("Invalid LNReader chapter entry")
        }
    }

    private fun parseNovelDetails(text: String): LNReaderNovelDetails {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw LNReaderChapterCatalogueException("Invalid LNReader novel details")
        val rawTotal = obj["totalPages"]
        val totalPages = if (rawTotal == null || rawTotal is JsonNull) 0 else
            rawTotal.asStringOrNull()?.toIntOrNull()
                ?: throw LNReaderChapterCatalogueException("Invalid LNReader chapter page count")
        val rawChapters = obj["chapters"]
        val chapters = if ((rawChapters == null || rawChapters is JsonNull) && totalPages > 0) {
            emptyList() // Older paginated plugins omit the first list.
        } else parseChapterArray(rawChapters)
        val rating = obj["rating"].asStringOrNull()?.toFloatOrNull()?.takeIf { it > 0f }?.let { (it / 5f).coerceIn(0f, 1f) }
        val info = (obj["info"] as? JsonArray)?.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val label = o["label"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val value = o["value"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            label to value
        }.orEmpty()
        val genres = when (val g = obj["genres"]) {
            is JsonArray -> g.mapNotNull { it.asStringOrNull() }
            is JsonPrimitive -> g.contentOrNull?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            else -> emptyList()
        }
        return LNReaderNovelDetails(
            name = obj["name"].asStringOrNull() ?: "Unknown",
            path = obj["path"].asStringOrNull() ?: obj["url"].asStringOrNull() ?: "",
            cover = obj["cover"].asStringOrNull().orEmpty(),
            author = obj["author"].asStringOrNull().orEmpty(),
            summary = obj["summary"].asStringOrNull() ?: obj["description"].asStringOrNull() ?: "",
            genres = genres,
            status = obj["status"].asStringOrNull().orEmpty(),
            chapters = chapters,
            totalPages = totalPages,
            artist = obj["artist"].asStringOrNull().orEmpty(),
            rating = rating,
            info = info,
            publicUrl = obj["publicUrl"].asStringOrNull()?.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        private const val TIMEOUT_MILLIS = 30_000L
        private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }

        /**
         * Creates the context: native bindings, polyfills, `require` modules, then the plugin bundle. The engine is
         * closed when loading fails.
         */
        @OptIn(ExperimentalEncodingApi::class)
        suspend fun load(
            engine: LNReaderJsEngine,
            jsCode: String,
            pluginId: String,
            http: LNReaderHttp,
            storage: LNReaderStorage,
            crypto: LNReaderCrypto? = null,
            cookies: LNReaderCookieJar? = null,
            log: (level: String, message: String) -> Unit = { _, _ -> },
            web: LNReaderWebView? = null,
            timeoutMillis: Long = TIMEOUT_MILLIS,
            userAgent: String? = http.userAgent,
            site: SourceSite? = null,
            // Non-null selects the actual full library. No fallback is permitted for this context.
            resourceBudget: LNReaderResourceBudget? = null,
        ): LNReaderPluginContext {
            val fetch = LNReaderFetch(http, cookies, userAgent, site, resourceBudget)
            val context = LNReaderPluginContext(engine, pluginId, fetch, userAgent, timeoutMillis, log, resourceBudget)
            try {
                engine.defineFunction("__nativeFetchStart") { args ->
                    val id = args.getOrNull(0) ?: return@defineFunction null
                    context.startFetch(id, args.getOrNull(1).orEmpty(), args.getOrNull(2), args.getOrNull(3))
                    null
                }
                engine.defineFunction("__nativeFetchTake") { args -> args.getOrNull(0)?.let(context::takeResponse) }
                if (web != null) engine.defineFunction("__nativeWebviewStart") { args ->
                    val id = args.getOrNull(0) ?: return@defineFunction null
                    context.startWebviewFetch(web, id, args.getOrNull(1).orEmpty(), args.getOrNull(2))
                    null
                }
                engine.defineFunction("__nativeConsole") { args ->
                    log(args.getOrNull(0) ?: "log", args.drop(1).joinToString(" ") { it ?: "null" })
                    null
                }
                if (resourceBudget == null) {
                    val cheerio = LNReaderCheerio()
                    engine.defineFunction("__nativeCheerio") { args -> cheerio.call(args) }
                } else {
                    engine.defineFunction("__lnCheerioResourceFailure") { args ->
                        val message = if (args.firstOrNull() == "result")
                            "LNReader result exceeds its staged resource budget"
                        else "LNReader Cheerio exhausted its engine resource budget"
                        resourceBudget.fail(LNReaderResourceLimitException(message))
                        null
                    }
                }
                engine.defineFunction("__nativeAesGcmDecrypt") { args ->
                    val key = args.getOrNull(0) ?: return@defineFunction null
                    val iv = args.getOrNull(1) ?: return@defineFunction null
                    val data = args.getOrNull(2) ?: return@defineFunction null
                    runCatching {
                        crypto?.aesGcmDecrypt(Base64.decode(key), Base64.decode(iv), Base64.decode(data))?.let(Base64::encode)
                    }.getOrNull()
                }
                engine.defineFunction("__lnStorageGet") { args -> args.getOrNull(0)?.let { storage.get(pluginId, it) } }
                engine.defineFunction("__lnStorageSet") { args ->
                    val key = args.getOrNull(0)
                    val item = args.getOrNull(1)
                    if (key != null && item != null) storage.set(pluginId, key, item)
                    null
                }
                engine.defineFunction("__lnStorageDelete") { args ->
                    args.getOrNull(0)?.let { storage.delete(pluginId, it) }
                    null
                }
                engine.defineFunction("__lnStorageKeys") { _ ->
                    JsonArray(storage.keys(pluginId).map(::JsonPrimitive)).toString()
                }

                withTimeoutOrNull(timeoutMillis) {
                context.evaluateGuarded(NATIVE_FETCH, "<native-fetch>")
                context.evaluateGuarded(LNReaderScripts.fetchScript(), "<fetch-bridge>")
                context.evaluateGuarded(LNReaderScripts.consoleScript(), "<console>")
                context.evaluateGuarded(LNREADER_URL_POLYFILL, "<url-polyfill>")
                context.evaluateGuarded(LNReaderScripts.polyfillScript(), "<polyfills>")
                context.evaluateGuarded(LNReaderUpstreamLibraries.script(), "<upstream-libraries>")
                if (resourceBudget != null) context.evaluateGuarded(LNReaderUpstreamCheerio.script(), "<upstream-cheerio>")
                context.evaluateGuarded(LNReaderScripts.moduleStubs(realCheerio = resourceBudget != null), "<module-stubs>")
                context.evaluateGuarded(jsCode, "<lnreader-plugin>")
                val sanitized = context.sanitizedId
                context.evaluateGuarded("""
                    (function() {
                        var plugin = (typeof exports !== 'undefined' && exports.default) ||
                                     (typeof exports !== 'undefined' && exports) ||
                                     (typeof module !== 'undefined' && module.exports && module.exports.default) ||
                                     (typeof module !== 'undefined' && module.exports);
                        if (plugin && typeof plugin === 'function') {
                            plugin = new plugin();
                        }
                        globalThis.__plugin_$sanitized = plugin;
                    })();
                    undefined;
                """.trimIndent(), "<plugin-init>")
                true
                } ?: run {
                    val message = "Loading the plugin timed out after ${timeoutMillis / 1000} s"
                    resourceBudget?.let { throw it.fail(LNReaderResourceLimitException(message)) }
                    throw LNReaderJsException(message)
                }
                return context
            } catch (error: Throwable) {
                if (resourceBudget != null) context.closeAndJoin() else context.close()
                throw if (error is LNReaderJsException) LNReaderJsException("Failed to load plugin $pluginId: ${error.message}", error)
                else error
            }
        }

        /**
         * The promise-based native fetch every engine uses: the host performs the request started by
         * `__nativeFetchStart` and later calls `__lnFetchSettle(id)`, which reads the response JSON.
         */
        private val NATIVE_FETCH = """
            (function() {
                var pending = {};
                var next = 0;
                globalThis.__nativeFetch = function(url, init, bodyBase64) {
                    return new Promise(function(resolve) {
                        var id = String(next++);
                        pending[id] = resolve;
                        __nativeFetchStart(id, String(url), init == null ? null : String(init),
                            bodyBase64 == null ? null : String(bodyBase64));
                    });
                };
                if (typeof __nativeWebviewStart === 'function') {
                    globalThis.__lnWebviewFetch = function(url, options) {
                        return new Promise(function(resolve) {
                            var id = String(next++);
                            pending[id] = function(text) {
                                var result = null;
                                try { result = JSON.parse(text); } catch (e) {}
                                resolve(result && typeof result === 'object' ? result : { ok: false, html: '' });
                            };
                            __nativeWebviewStart(id, String(url), JSON.stringify(options || {}));
                        });
                    };
                }
                globalThis.__lnFetchSettle = function(id) {
                    var resolve = pending[id];
                    delete pending[id];
                    if (resolve) resolve(__nativeFetchTake(id));
                };
            })();
            undefined;
        """.trimIndent()

        internal fun escapeForJs(str: String): String = str
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")

        private fun jsString(value: String): String = JsonPrimitive(value).toString()
    }
}

data class LNReaderNovelItem(
    val name: String,
    val path: String,
    val cover: String = "",
    /** Result of the plugin's own `resolveUrl`, when it declares one. */
    val publicUrl: String? = null,
)

data class LNReaderNovelDetails(
    val name: String,
    val path: String,
    val cover: String = "",
    val author: String = "",
    val summary: String = "",
    val genres: List<String> = emptyList(),
    val status: String = "",
    val chapters: List<LNReaderChapter> = emptyList(),
    val totalPages: Int = 0,
    val artist: String = "",
    /** Normalised to 0..1, null when the plugin gives none. */
    val rating: Float? = null,
    /** Display-ready extra stats (`label` to `value`). */
    val info: List<Pair<String, String>> = emptyList(),
    val publicUrl: String? = null,
)

data class LNReaderChapter(
    val name: String,
    val path: String,
    val releaseTime: String? = null,
    val chapterNumber: String? = null,
    val page: String? = null,
)

data class LNReaderFilter(val key: String, val label: String, val type: String, val options: List<LNReaderFilterOption>)

data class LNReaderFilterOption(val label: String, val value: String)

/** One of a plugin's `pluginSettings`: [type] is LNReader's `Text`, `Switch`, `Select` or `CheckboxGroup`. */
data class LNReaderPluginSetting(
    val key: String,
    val label: String,
    val type: String,
    val defaultValue: JsonElement,
    val options: List<LNReaderFilterOption> = emptyList(),
)
