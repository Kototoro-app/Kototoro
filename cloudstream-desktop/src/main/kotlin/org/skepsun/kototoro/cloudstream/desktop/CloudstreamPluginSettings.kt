package org.skepsun.kototoro.cloudstream.desktop

import android.content.Context
import android.content.SharedPreferences
import com.lagradost.cloudstream3.CloudStreamApp
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import java.util.Collections
import java.util.WeakHashMap

/**
 * The settings a plugin was seen reading. Plugins draw their settings with Android views this host cannot show, but
 * they read them by key with a default (`getBoolean("use_tmdb", true)`), which names the setting, its type and its
 * default; the source settings page lists those for editing instead.
 *
 * [PluginBytecodeRewriter] sends a plugin's `getSharedPreferences` calls to [open], whichever context they are made
 * on, so what is recorded belongs to the calling plugin for certain. The list is kept across restarts: most settings
 * are only read once the plugin does something.
 */
object CloudstreamPluginSettings {
    private const val STORE = "cloudstream_plugin_settings"
    /** Where `CloudStreamApp.getKey` reads; its values are JSON. */
    internal const val APP_STORE = "cloudstream_app_compat"
    private const val MAX_ENTRIES = 80
    private const val MAX_KEY_LENGTH = 64
    private const val MAX_VALUE_LENGTH = 2000

    private val recorders = Collections.synchronizedMap(WeakHashMap<ClassLoader, Recorder>())
    private val walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)
    private val json = Json { ignoreUnknownKeys = true }

    internal enum class Type { TOGGLE, TEXT, INTEGER, LONG, FLOAT, TEXT_SET, APP }

    /** [default] as the text the row shows; null when the plugin gave none. */
    @Serializable
    internal data class Entry(val file: String, val key: String, val type: Type, val default: String? = null) {
        val id: String get() = (if (type == Type.TEXT_SET) "plugin-set:" else "plugin:") + file + "/" + key
    }

    /** Attributes what classes of [loader] read to plugin [id], from its first instruction on. */
    internal fun bind(loader: ClassLoader, id: String, context: Context?): Recorder =
        Recorder(id, context).also { recorders[loader] = it }

    /** `context.getSharedPreferences(name, mode)` as a plugin's rewritten classes call it. */
    @JvmStatic
    fun open(context: Context, name: String?, mode: Int): SharedPreferences =
        record(context.getSharedPreferences(name, mode), name, walker.callerClass)

    /** [preferences] as [caller] should see them: recording for a plugin's class, as they are for the host's. */
    internal fun record(preferences: SharedPreferences, name: String?, caller: Class<*>): SharedPreferences {
        val recorder = caller.classLoader?.let(recorders::get)
        return if (recorder == null || name == null) preferences else RecordingPreferences(preferences, name, recorder)
    }

    /** Notes a `CloudStreamApp.getKey(path)`; its type and default stay unknown, as the read is inlined around them. */
    internal fun onAppKeyRead(path: String) {
        if (recorders.isEmpty()) return
        val known = synchronized(recorders) { recorders.values.toList() }
        if (!isSettingKey(path) || known.any { it.has(APP_STORE, path) }) return
        val recorder = walker.walk { frames ->
            frames.limit(MAX_FRAMES).map { it.declaringClass.classLoader?.let(recorders::get) }
                .filter { it != null }.findFirst().orElse(null)
        }
        recorder?.note(Entry(APP_STORE, path, Type.APP))
    }

    /** Keys holding per-title data or addresses are caches, not settings. */
    private fun isSettingKey(key: String): Boolean =
        key.isNotBlank() && key.length <= MAX_KEY_LENGTH && "://" !in key && !DIGITS.containsMatchIn(key)

    /** What one plugin read. */
    internal class Recorder(private val pluginId: String, private val context: Context?) {
        private val store = context?.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        private val entries = LinkedHashMap<Pair<String, String>, Entry>()

        init {
            store?.getString(pluginId, null)?.let { saved ->
                runCatching { json.decodeFromString<List<Entry>>(saved) }.getOrNull()
                    ?.forEach { entries[it.file to it.key] = it }
            }
        }

        fun has(file: String, key: String): Boolean = synchronized(entries) { (file to key) in entries }

        fun note(entry: Entry) {
            if (!isSettingKey(entry.key)) return
            synchronized(entries) {
                val known = entries[entry.file to entry.key]
                if (known == entry || known == null && entries.size >= MAX_ENTRIES) return
                entries[entry.file to entry.key] = entry
                store?.edit()?.putString(pluginId, json.encodeToString(entries.values.toList()))?.apply()
            }
        }

        fun nodes(): List<SourcePreferenceNode> {
            val context = context ?: return emptyList()
            return synchronized(entries) { entries.values.toList() }.mapNotNull { node(it, context) }
        }

        private fun node(entry: Entry, context: Context): SourcePreferenceNode? {
            val value = current(entry, context.getSharedPreferences(entry.file, Context.MODE_PRIVATE)) ?: return null
            if (value is SourcePreferenceValue.Text && (value.value.length > MAX_VALUE_LENGTH || isDocument(value.value))) {
                return null
            }
            val toggle = value is SourcePreferenceValue.Toggle
            return SourcePreferenceNode(
                id = entry.id, key = entry.key, title = entry.key,
                summary = if (entry.type == Type.TEXT_SET) "每行一个值" else "",
                kind = if (toggle) SourcePreferenceKind.TOGGLE else SourcePreferenceKind.TEXT,
                enabled = true, visible = true, value = value,
                defaultValue = if (toggle) SourcePreferenceValue.Toggle(entry.default.toBoolean())
                else SourcePreferenceValue.Text(entry.default.orEmpty()),
                isSecret = !toggle && SECRET.containsMatchIn(entry.key),
            )
        }

        /** The stored value as its row shows it; null when it is not one a row can edit. */
        private fun current(entry: Entry, preferences: SharedPreferences): SourcePreferenceValue? {
            val stored = preferences.all[entry.key]
            return when (entry.type) {
                Type.TOGGLE -> SourcePreferenceValue.Toggle(stored as? Boolean ?: entry.default.toBoolean())
                Type.TEXT_SET -> SourcePreferenceValue.Text(
                    (stored as? Set<*>)?.joinToString("\n") ?: entry.default.orEmpty(),
                )
                Type.APP -> {
                    val text = stored as? String ?: return SourcePreferenceValue.Text("")
                    val value = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonPrimitive ?: return null
                    when {
                        value is JsonNull -> SourcePreferenceValue.Text("")
                        !value.isString && value.content in BOOLEANS -> SourcePreferenceValue.Toggle(value.content.toBoolean())
                        else -> SourcePreferenceValue.Text(value.content)
                    }
                }
                else -> SourcePreferenceValue.Text(stored?.toString() ?: entry.default.orEmpty())
            }
        }

        /** Stores an edit; a text equal to the plugin's default (or blank where it has none) removes the value. */
        fun update(nodeId: String, value: SourcePreferenceValue): SourcePreferenceUpdateStatus {
            val entry = synchronized(entries) { entries.values.firstOrNull { it.id == nodeId } }
                ?: throw SourceInvalidArgumentException()
            val editor = requireNotNull(context).getSharedPreferences(entry.file, Context.MODE_PRIVATE).edit()
            val key = entry.key
            if (value is SourcePreferenceValue.Toggle) {
                when (entry.type) {
                    Type.TOGGLE -> editor.putBoolean(key, value.value)
                    Type.APP -> editor.putString(key, value.value.toString())
                    else -> return SourcePreferenceUpdateStatus.REJECTED
                }
            } else {
                val text = (value as? SourcePreferenceValue.Text)?.value ?: return SourcePreferenceUpdateStatus.REJECTED
                when {
                    entry.type == Type.TOGGLE -> return SourcePreferenceUpdateStatus.REJECTED
                    text == entry.default.orEmpty() -> editor.remove(key)
                    entry.type == Type.TEXT -> editor.putString(key, text)
                    entry.type == Type.INTEGER ->
                        editor.putInt(key, text.trim().toIntOrNull() ?: return SourcePreferenceUpdateStatus.REJECTED)
                    entry.type == Type.LONG ->
                        editor.putLong(key, text.trim().toLongOrNull() ?: return SourcePreferenceUpdateStatus.REJECTED)
                    entry.type == Type.FLOAT ->
                        editor.putFloat(key, text.trim().toFloatOrNull() ?: return SourcePreferenceUpdateStatus.REJECTED)
                    entry.type == Type.TEXT_SET ->
                        editor.putStringSet(key, text.lines().map(String::trim).filter(String::isNotEmpty).toSet())
                    // Unquoted, a number or a truth value reads back as that type and as a text alike.
                    else -> editor.putString(key, if (SCALAR.matches(text)) text else JsonPrimitive(text).toString())
                }
            }
            return if (editor.commit()) SourcePreferenceUpdateStatus.ACCEPTED
            else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
        }

        private fun isDocument(text: String) = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
    }

    /** A plugin's preferences, noting each key it asks for with its type and default. */
    private class RecordingPreferences(
        private val delegate: SharedPreferences,
        private val file: String,
        private val recorder: Recorder,
    ) : SharedPreferences by delegate {
        private fun note(key: String?, type: Type, default: String?) {
            if (key != null) recorder.note(Entry(file, key, type, default))
        }

        override fun getString(key: String?, defValue: String?): String? {
            note(key, Type.TEXT, defValue)
            return delegate.getString(key, defValue)
        }

        override fun getBoolean(key: String?, defValue: Boolean): Boolean {
            note(key, Type.TOGGLE, defValue.toString())
            return delegate.getBoolean(key, defValue)
        }

        override fun getInt(key: String?, defValue: Int): Int {
            note(key, Type.INTEGER, defValue.toString())
            return delegate.getInt(key, defValue)
        }

        override fun getLong(key: String?, defValue: Long): Long {
            note(key, Type.LONG, defValue.toString())
            return delegate.getLong(key, defValue)
        }

        override fun getFloat(key: String?, defValue: Float): Float {
            note(key, Type.FLOAT, defValue.toString())
            return delegate.getFloat(key, defValue)
        }

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            note(key, Type.TEXT_SET, defValues?.joinToString("\n"))
            return delegate.getStringSet(key, defValues)
        }
    }

    private const val MAX_FRAMES = 16L
    private val DIGITS = Regex("\\d{5,}")
    private val BOOLEANS = setOf("true", "false")
    private val SCALAR = Regex("true|false|-?(0|[1-9]\\d{0,14})(\\.\\d+)?")
    private val SECRET = Regex("token|passw|secret|cookie|api_?key|auth(?!or)", RegexOption.IGNORE_CASE)
}
