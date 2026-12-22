package org.skepsun.kototoro.legado.host

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.skepsun.kototoro.core.model.jsonsource.LegadoBookSource
import org.skepsun.kototoro.core.parser.legado.LegadoUrlRules
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceScreen
import org.skepsun.kototoro.core.source.SourcePreferenceUpdate
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences
import java.security.MessageDigest

/**
 * Exposes a Legado book source's variables (`variableComment`, `sourceVariable`, book default `custom`) and login
 * controls (`loginUrl`, `loginUi`, `loginCheckJs`, clear) as a [SourcePreferenceScreen]. Values live under the same
 * keys Android uses in `legado_source_store` and `legado_book_store`, so scripts read and write them transparently.
 */
internal object LegadoSourcePreferences {
    const val GROUP_VARS = "legado:vars"
    const val NODE_VARIABLE_COMMENT = "legado:variableComment"
    const val NODE_SOURCE_VARIABLE = "legado:sourceVariable"
    const val NODE_BOOK_DEFAULT_CUSTOM = "legado:bookDefaultCustom"
    const val GROUP_LOGIN = "legado:login"
    const val NODE_LOGIN_BROWSER = "legado:loginBrowser"
    const val NODE_LOGIN_RUN = "legado:loginRun"
    const val NODE_LOGIN_CHECK = "legado:loginCheck"
    const val NODE_LOGIN_CLEAR = "legado:loginClear"
    const val LOGIN_FIELD_PREFIX = "legado:loginField:"
    const val LOGIN_BUTTON_PREFIX = "legado:loginButton:"

    private const val MAX_MESSAGE_LENGTH = 200
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class LoginUiItem(val name: String, val type: String, val action: String? = null)

    fun screen(
        source: LegadoHostSource,
        sourcePreferences: SourcePreferences?,
        bookPreferences: SourcePreferences?,
        runScript: (String) -> Any?,
    ): SourcePreferenceScreen {
        val sourceKey = source.config.bookSourceUrl.trim()
        val loginItems = if (sourceKey.isNotEmpty()) parseLoginUi(source.config.loginUi, runScript) else emptyList()
        return buildScreen(source, sourceKey, loginItems, sourcePreferences, bookPreferences)
    }

    suspend fun update(
        source: LegadoHostSource,
        revision: String,
        nodeId: String,
        value: SourcePreferenceValue,
        sourcePreferences: SourcePreferences?,
        bookPreferences: SourcePreferences?,
        runScript: suspend (String) -> Any?,
        evalExpression: suspend (String) -> Any?,
    ): SourcePreferenceUpdate {
        val sourceKey = source.config.bookSourceUrl.trim()
        val loginItems = if (sourceKey.isNotEmpty()) {
            parseLoginUi(source.config.loginUi) { _ -> null }.ifEmpty {
                resolveLoginUiWithScript(source.config.loginUi, runScript)
            }
        } else {
            emptyList()
        }
        val current = buildScreen(source, sourceKey, loginItems, sourcePreferences, bookPreferences)
        if (current.revision != revision) {
            return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
        }
        if (sourceKey.isEmpty()) {
            return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
        }

        val (status, message) = when {
            nodeId == NODE_SOURCE_VARIABLE -> {
                val text = (value as? SourcePreferenceValue.Text)?.value?.trim()
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val store = sourcePreferences
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.PERSISTENCE_FAILED, current)
                val ok = putText(store, sourceVariableKey(sourceKey), text.ifBlank { null })
                (if (ok) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED) to null
            }

            nodeId == NODE_BOOK_DEFAULT_CUSTOM -> {
                val text = (value as? SourcePreferenceValue.Text)?.value?.trim()
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val store = bookPreferences
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.PERSISTENCE_FAILED, current)
                val ok = putText(store, bookDefaultKey(sourceKey, "custom"), text.ifBlank { null })
                (if (ok) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED) to null
            }

            nodeId.startsWith(LOGIN_FIELD_PREFIX) -> {
                val index = nodeId.removePrefix(LOGIN_FIELD_PREFIX).toIntOrNull()
                val item = index?.let { loginItems.getOrNull(it) }
                    ?.takeIf { it.type.equals("text", true) || it.type.equals("password", true) }
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val text = (value as? SourcePreferenceValue.Text)?.value
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val store = sourcePreferences
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.PERSISTENCE_FAILED, current)
                val ok = putText(store, sourceKvKey(sourceKey, item.name), text.ifEmpty { null })
                (if (ok) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED) to null
            }

            nodeId.startsWith(LOGIN_BUTTON_PREFIX) -> {
                val index = nodeId.removePrefix(LOGIN_BUTTON_PREFIX).toIntOrNull()
                val item = index?.let { loginItems.getOrNull(it) }
                    ?.takeIf { it.type.equals("button", true) }
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val action = item.action?.trim().orEmpty()
                if (action.isEmpty()) return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val script = withLoginJsPrefix(source.config, action)
                val feedback = runCatching { runScript(script) }
                    .fold(
                        onSuccess = { it?.toString()?.trim()?.take(MAX_MESSAGE_LENGTH).orEmpty().ifBlank { "完成" } },
                        onFailure = { it.message?.trim()?.take(MAX_MESSAGE_LENGTH).orEmpty().ifBlank { "执行失败" } },
                    )
                SourcePreferenceUpdateStatus.ACCEPTED to feedback
            }

            nodeId == NODE_LOGIN_RUN -> {
                val loginJs = loginJsBody(source.config)
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val script = """$loginJs
                    if (typeof login == 'function') {
                        login.apply(this);
                    } else {
                        throw('Function login not implements!!!');
                    }
                """.trimIndent()
                val feedback = runCatching { runScript(script) }
                    .fold(
                        onSuccess = { it?.toString()?.trim()?.take(MAX_MESSAGE_LENGTH).orEmpty().ifBlank { "完成" } },
                        onFailure = { it.message?.trim()?.take(MAX_MESSAGE_LENGTH).orEmpty().ifBlank { "执行失败" } },
                    )
                SourcePreferenceUpdateStatus.ACCEPTED to feedback
            }

            nodeId == NODE_LOGIN_CHECK -> {
                val checkJs = source.config.loginCheckJs?.trim().orEmpty()
                if (checkJs.isEmpty()) return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
                val script = withLoginJsPrefix(source.config, checkJs)
                val feedback = runCatching { evalExpression(script) }
                    .fold(
                        onSuccess = { it?.toString()?.trim()?.take(MAX_MESSAGE_LENGTH).orEmpty().ifBlank { "完成" } },
                        onFailure = { it.message?.trim()?.take(MAX_MESSAGE_LENGTH).orEmpty().ifBlank { "执行失败" } },
                    )
                SourcePreferenceUpdateStatus.ACCEPTED to feedback
            }

            nodeId == NODE_LOGIN_CLEAR -> {
                val store = sourcePreferences
                    ?: return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.PERSISTENCE_FAILED, current)
                val prefix = sourceKvPrefix(sourceKey)
                val removals = buildMap<String, SourcePreferenceValue?> {
                    put(sourceVariableKey(sourceKey), null)
                    put(loginInfoKey(sourceKey), null)
                    put(loginHeaderKey(sourceKey), null)
                    store.snapshot().keys.filter { it.startsWith(prefix) }.forEach { put(it, null) }
                }
                val ok = store.edit(SourcePreferenceEdit(changes = removals))
                (if (ok) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED) to
                    if (ok) "已清理" else null
            }

            else -> return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, current)
        }

        val next = buildScreen(source, sourceKey, loginItems, sourcePreferences, bookPreferences)
        return SourcePreferenceUpdate(status, next, message)
    }

    private fun buildScreen(
        source: LegadoHostSource,
        sourceKey: String,
        loginItems: List<LoginUiItem>,
        sourcePreferences: SourcePreferences?,
        bookPreferences: SourcePreferences?,
    ): SourcePreferenceScreen {
        val nodes = mutableListOf<SourcePreferenceNode>()
        val sourceSnap = sourcePreferences?.snapshot().orEmpty()
        val bookSnap = bookPreferences?.snapshot().orEmpty()

        if (sourceKey.isNotEmpty()) {
            val varChildren = mutableListOf<SourcePreferenceNode>()
            source.config.variableComment?.trim()?.takeIf { it.isNotEmpty() }?.let { comment ->
                varChildren += SourcePreferenceNode(
                    id = NODE_VARIABLE_COMMENT,
                    key = null,
                    title = "变量说明",
                    summary = comment,
                    kind = SourcePreferenceKind.INFO,
                    enabled = true,
                    visible = true,
                )
            }
            val currentSourceVar = (sourceSnap[sourceVariableKey(sourceKey)] as? SourcePreferenceValue.Text)?.value.orEmpty()
            varChildren += SourcePreferenceNode(
                id = NODE_SOURCE_VARIABLE,
                key = sourceVariableKey(sourceKey),
                title = "源变量",
                summary = "书源脚本通过 source.getVariable / setVariable 读写的值。留空表示不设置。",
                kind = SourcePreferenceKind.TEXT,
                enabled = sourcePreferences != null,
                visible = true,
                value = SourcePreferenceValue.Text(currentSourceVar),
                defaultValue = SourcePreferenceValue.Text(""),
            )
            if (bookPreferences != null) {
                val key = bookDefaultKey(sourceKey, "custom")
                val currentBookVar = (bookSnap[key] as? SourcePreferenceValue.Text)?.value.orEmpty()
                varChildren += SourcePreferenceNode(
                    id = NODE_BOOK_DEFAULT_CUSTOM,
                    key = key,
                    title = "书籍变量（custom）默认值",
                    summary = "用于限制章节加载上限（聚合源常用）。-1 表示不限制；留空表示不设置。",
                    kind = SourcePreferenceKind.TEXT,
                    enabled = true,
                    visible = true,
                    value = SourcePreferenceValue.Text(currentBookVar),
                    defaultValue = SourcePreferenceValue.Text(""),
                )
            }
            nodes += SourcePreferenceNode(
                id = GROUP_VARS,
                key = null,
                title = "源变量",
                summary = "",
                kind = SourcePreferenceKind.GROUP,
                enabled = true,
                visible = true,
                children = varChildren,
            )

            val browserLoginUrl = resolveLoginUrl(source.config)
            val hasLoginJs = loginJsBody(source.config) != null
            val hasCheckJs = !source.config.loginCheckJs.isNullOrBlank()
            if (browserLoginUrl != null || loginItems.isNotEmpty() || hasLoginJs || hasCheckJs) {
                val loginChildren = mutableListOf<SourcePreferenceNode>()
                if (browserLoginUrl != null) {
                    loginChildren += SourcePreferenceNode(
                        id = NODE_LOGIN_BROWSER,
                        key = null,
                        title = "浏览器登录",
                        summary = browserLoginUrl,
                        kind = SourcePreferenceKind.ACTION,
                        enabled = true,
                        visible = true,
                        actionUrl = browserLoginUrl,
                    )
                }
                loginItems.forEachIndexed { index, item ->
                    when (item.type.lowercase()) {
                        "text", "password" -> {
                            val key = sourceKvKey(sourceKey, item.name)
                            val current = (sourceSnap[key] as? SourcePreferenceValue.Text)?.value.orEmpty()
                            loginChildren += SourcePreferenceNode(
                                id = "$LOGIN_FIELD_PREFIX$index",
                                key = key,
                                title = item.name,
                                summary = "",
                                kind = SourcePreferenceKind.TEXT,
                                enabled = sourcePreferences != null,
                                visible = true,
                                value = SourcePreferenceValue.Text(current),
                                defaultValue = SourcePreferenceValue.Text(""),
                                isSecret = item.type.equals("password", ignoreCase = true),
                            )
                        }

                        "button" -> if (!item.action.isNullOrBlank()) {
                            loginChildren += SourcePreferenceNode(
                                id = "$LOGIN_BUTTON_PREFIX$index",
                                key = null,
                                title = item.name,
                                summary = "",
                                kind = SourcePreferenceKind.ACTION,
                                enabled = true,
                                visible = true,
                            )
                        }
                    }
                }
                if (hasLoginJs && loginItems.isEmpty()) {
                    loginChildren += SourcePreferenceNode(
                        id = NODE_LOGIN_RUN,
                        key = null,
                        title = "登录",
                        summary = "",
                        kind = SourcePreferenceKind.ACTION,
                        enabled = true,
                        visible = true,
                    )
                }
                if (hasCheckJs) {
                    loginChildren += SourcePreferenceNode(
                        id = NODE_LOGIN_CHECK,
                        key = null,
                        title = "检测登录状态",
                        summary = "",
                        kind = SourcePreferenceKind.ACTION,
                        enabled = true,
                        visible = true,
                    )
                }
                loginChildren += SourcePreferenceNode(
                    id = NODE_LOGIN_CLEAR,
                    key = null,
                    title = "清理登录信息",
                    summary = "清空该源的 sourceVariable、loginInfo、loginHeader 与登录表单缓存",
                    kind = SourcePreferenceKind.ACTION,
                    enabled = sourcePreferences != null,
                    visible = true,
                )
                nodes += SourcePreferenceNode(
                    id = GROUP_LOGIN,
                    key = null,
                    title = "登录",
                    summary = "",
                    kind = SourcePreferenceKind.GROUP,
                    enabled = true,
                    visible = true,
                    children = loginChildren,
                )
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(source.id.toByteArray(Charsets.UTF_8))
        digest.update(sourceKey.toByteArray(Charsets.UTF_8))
        digest.update(source.config.loginUi.orEmpty().toByteArray(Charsets.UTF_8))
        digest.update(source.config.loginUrl.orEmpty().toByteArray(Charsets.UTF_8))
        digest.update(source.config.loginCheckJs.orEmpty().toByteArray(Charsets.UTF_8))
        digest.update(source.config.variableComment.orEmpty().toByteArray(Charsets.UTF_8))
        val prefix = sourceKvPrefix(sourceKey)
        sourceSnap.entries
            .filter {
                it.key == sourceVariableKey(sourceKey) ||
                    it.key == loginInfoKey(sourceKey) ||
                    it.key == loginHeaderKey(sourceKey) ||
                    it.key.startsWith(prefix)
            }
            .sortedBy { it.key }
            .forEach { (key, value) ->
                digest.update(key.toByteArray(Charsets.UTF_8))
                digest.update((value as? SourcePreferenceValue.Text)?.value.orEmpty().toByteArray(Charsets.UTF_8))
            }
        val bookKey = bookDefaultKey(sourceKey, "custom")
        digest.update((bookSnap[bookKey] as? SourcePreferenceValue.Text)?.value.orEmpty().toByteArray(Charsets.UTF_8))
        val revision = digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        return SourcePreferenceScreen(source.ref, revision, nodes)
    }

    internal fun parseLoginUi(rawLoginUi: String?, runScript: (String) -> Any?): List<LoginUiItem> {
        val raw = rawLoginUi?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val resolved = resolveMaybeJs(raw, runScript).trim()
        if (resolved.isEmpty()) return emptyList()
        val element = runCatching { json.parseToJsonElement(resolved) }.getOrNull()
            ?: runCatching {
                val encoded = runScript("var __ui = $resolved; JSON.stringify(__ui);")?.toString().orEmpty()
                json.parseToJsonElement(encoded)
            }.getOrNull()
            ?: return emptyList()
        return decodeLoginUiArray(element as? JsonArray ?: return emptyList())
    }

    private suspend fun resolveLoginUiWithScript(rawLoginUi: String?, runScript: suspend (String) -> Any?): List<LoginUiItem> {
        val raw = rawLoginUi?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val resolved = when {
            raw.startsWith("@js:", ignoreCase = true) ->
                runCatching { runScript(raw.substring(4))?.toString().orEmpty() }.getOrDefault("")
            raw.startsWith("<js>", ignoreCase = true) && raw.contains("</js>", ignoreCase = true) ->
                runCatching {
                    runScript(raw.substringAfter("<js>", "").substringBeforeLast("</js>", ""))?.toString().orEmpty()
                }.getOrDefault("")
            else -> raw
        }.trim()
        if (resolved.isEmpty()) return emptyList()
        val element = runCatching { json.parseToJsonElement(resolved) }.getOrNull()
            ?: runCatching {
                val encoded = runScript("var __ui = $resolved; JSON.stringify(__ui);")?.toString().orEmpty()
                json.parseToJsonElement(encoded)
            }.getOrNull()
            ?: return emptyList()
        return decodeLoginUiArray(element as? JsonArray ?: return emptyList())
    }

    private fun decodeLoginUiArray(array: JsonArray): List<LoginUiItem> = array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val action = (obj["action"] as? JsonPrimitive)?.contentOrNull
        if (name.isEmpty() || type.isEmpty()) return@mapNotNull null
        LoginUiItem(name = name, type = type, action = action)
    }

    private fun resolveMaybeJs(text: String, runScript: (String) -> Any?): String {
        val trimmed = text.trim()
        if (trimmed.startsWith("@js:", ignoreCase = true)) {
            return runCatching { runScript(trimmed.substring(4))?.toString().orEmpty() }.getOrDefault("")
        }
        if (trimmed.startsWith("<js>", ignoreCase = true) && trimmed.contains("</js>", ignoreCase = true)) {
            val script = trimmed.substringAfter("<js>", "").substringBeforeLast("</js>", "")
            return runCatching { runScript(script)?.toString().orEmpty() }.getOrDefault("")
        }
        return trimmed
    }

    /** Returns an http(s) URL when `loginUrl` is a web address or relative path; null when it is JS or blank. */
    internal fun resolveLoginUrl(config: LegadoBookSource): String? {
        val raw = config.loginUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) return raw
        if (raw.startsWith("/") && !raw.contains('\n') && !raw.contains(';')) {
            return LegadoUrlRules.resolveUrl(config.bookSourceUrl, raw)
                .takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        }
        return null
    }

    /** Returns the JavaScript body when `loginUrl` is a script rather than a web address. */
    internal fun loginJsBody(config: LegadoBookSource): String? {
        val raw = config.loginUrl?.trim().orEmpty()
        if (raw.isEmpty() || resolveLoginUrl(config) != null) return null
        return when {
            raw.startsWith("@js:", ignoreCase = true) -> raw.substring(4).trim()
            raw.startsWith("<js>", ignoreCase = true) && raw.contains("</js>", ignoreCase = true) ->
                raw.substringAfter("<js>", "").substringBeforeLast("</js>", "").trim()
            else -> raw
        }.takeIf { it.isNotEmpty() }
    }

    private fun withLoginJsPrefix(config: LegadoBookSource, script: String): String {
        val prefix = loginJsBody(config) ?: return script
        return "$prefix\n$script"
    }

    private fun putText(store: SourcePreferences, key: String, value: String?): Boolean =
        store.edit(SourcePreferenceEdit(changes = mapOf(key to value?.let(SourcePreferenceValue::Text))))

    // Android's exact keys in legado_source_store / legado_book_store.
    fun sourceVariableKey(sourceKey: String): String = "sourceVariable_$sourceKey"
    fun loginInfoKey(sourceKey: String): String = "userInfo_$sourceKey"
    fun loginHeaderKey(sourceKey: String): String = "loginHeader_$sourceKey"
    fun sourceKvPrefix(sourceKey: String): String = "v_${sourceKey}_"
    fun sourceKvKey(sourceKey: String, key: String): String = "${sourceKvPrefix(sourceKey)}$key"
    fun bookDefaultKey(sourceKey: String, key: String): String =
        "bookVar_default_${sourceKey.hashCode().toString(16)}_$key"
}
