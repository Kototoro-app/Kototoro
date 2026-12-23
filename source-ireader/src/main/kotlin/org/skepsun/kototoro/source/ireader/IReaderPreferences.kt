package org.skepsun.kototoro.source.ireader

import ireader.core.prefs.Preference
import ireader.core.prefs.PreferenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences

/**
 * An extension's [PreferenceStore] over one namespace of the host's typed preference store, so values an extension
 * keeps (Android's bridge keeps them in memory only) survive restarts. Without a host store it stays in memory.
 */
internal class IReaderPreferenceStore(private val backing: SourcePreferences?) : PreferenceStore {
    /**
     * A key an extension read through [PreferenceStore]. IReader's API has no settings schema of its own, so the
     * keys (with their type and default) are what the extension asks for; that is what the settings screen offers.
     */
    @Serializable
    data class Declaration(val key: String, val type: String, val default: String)

    private val memory = HashMap<String, SourcePreferenceValue>()
    private val declarations = LinkedHashMap<String, Declaration>()
    private val revision = MutableStateFlow(0L)

    init {
        val saved = (read(META_KEY) as? SourcePreferenceValue.Text)?.value
        if (saved != null) {
            runCatching { METADATA_JSON.decodeFromString(META.codec, saved) }.getOrNull()
                ?.forEach { declarations[it.key] = it }
        }
    }

    val revisionId: Long get() = revision.value

    fun declarations(): List<Declaration> = synchronized(this) { declarations.values.toList() }

    fun read(key: String): SourcePreferenceValue? = backing?.snapshot()?.get(key) ?: synchronized(memory) { memory[key] }

    /** Writes a value; false reports a backing store that could not persist it. */
    fun write(key: String, value: SourcePreferenceValue?): Boolean {
        val saved = if (backing != null) backing.edit(SourcePreferenceEdit(changes = mapOf(key to value)))
        else { synchronized(memory) { if (value == null) memory.remove(key) else memory[key] = value }; true }
        revision.value++
        return saved
    }

    private fun declare(key: String, type: String, default: String) {
        if (key == META_KEY) return
        val added = synchronized(this) {
            if (declarations.containsKey(key)) false
            else { declarations[key] = Declaration(key, type, default); true }
        }
        if (!added) return
        val encoded = METADATA_JSON.encodeToString(META.codec, declarations())
        if (backing != null) backing.edit(SourcePreferenceEdit(changes = mapOf(META_KEY to SourcePreferenceValue.Text(encoded))))
        else synchronized(memory) { memory[META_KEY] = SourcePreferenceValue.Text(encoded) }
    }

    override fun getString(key: String, defaultValue: String): Preference<String> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.Text)?.value }, SourcePreferenceValue::Text,
            "string", defaultValue)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.LongInteger)?.value }, SourcePreferenceValue::LongInteger,
            "long", defaultValue.toString())

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.Integer)?.value }, SourcePreferenceValue::Integer,
            "int", defaultValue.toString())

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> = Typed(key, defaultValue,
        { (it as? SourcePreferenceValue.FloatBits)?.bits?.let(java.lang.Float::intBitsToFloat) },
        { SourcePreferenceValue.FloatBits(java.lang.Float.floatToRawIntBits(it)) }, "float", defaultValue.toString())

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.Toggle)?.value }, SourcePreferenceValue::Toggle,
            "boolean", defaultValue.toString())

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.TextSet)?.values }, SourcePreferenceValue::TextSet,
            "stringSet", defaultValue.sorted().joinToString(","))

    override fun <T> getObject(
        key: String, defaultValue: T, serializer: (T) -> String, deserializer: (String) -> T,
    ): Preference<T> = Typed(key, defaultValue,
        { value -> (value as? SourcePreferenceValue.Text)?.value?.let { runCatching { deserializer(it) }.getOrNull() } },
        { SourcePreferenceValue.Text(serializer(it)) }, "string", serializer(defaultValue))

    override fun <T> getJsonObject(
        key: String, defaultValue: T, serializer: KSerializer<T>, serializersModule: SerializersModule,
    ): Preference<T> {
        val json = Json { this.serializersModule = serializersModule; ignoreUnknownKeys = true }
        return getObject(key, defaultValue, { json.encodeToString(serializer, it) }, { json.decodeFromString(serializer, it) })
    }

    private inner class Typed<T>(
        private val key: String,
        private val default: T,
        private val decode: (SourcePreferenceValue) -> T?,
        private val encode: (T) -> SourcePreferenceValue,
        type: String,
        encodedDefault: String,
    ) : Preference<T> {
        init { declare(key, type, encodedDefault) }
        override fun key() = key
        override fun get(): T = read(key)?.let(decode) ?: default
        override fun set(value: T) { write(key, encode(value)) }
        override fun isSet() = read(key)?.let(decode) != null
        override fun delete() { write(key, null) }
        override fun defaultValue() = default
        override fun changes(): Flow<T> = revision.asStateFlow().map { get() }
        override fun stateIn(scope: CoroutineScope): StateFlow<T> = MutableStateFlow(get())
    }

    private object META {
        const val KEY = "__kototoro_preferences__"
        val codec = ListSerializer(Declaration.serializer())
    }

    private companion object {
        const val META_KEY = "__kototoro_preferences__"
        val METADATA_JSON = Json { ignoreUnknownKeys = true }
    }
}
