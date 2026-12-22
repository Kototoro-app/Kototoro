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
    private val memory = HashMap<String, SourcePreferenceValue>()
    private val revision = MutableStateFlow(0L)

    fun read(key: String): SourcePreferenceValue? = backing?.snapshot()?.get(key) ?: synchronized(memory) { memory[key] }

    fun write(key: String, value: SourcePreferenceValue?) {
        if (backing != null) backing.edit(SourcePreferenceEdit(changes = mapOf(key to value)))
        else synchronized(memory) { if (value == null) memory.remove(key) else memory[key] = value }
        revision.value++
    }

    override fun getString(key: String, defaultValue: String): Preference<String> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.Text)?.value }, SourcePreferenceValue::Text)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.LongInteger)?.value }, SourcePreferenceValue::LongInteger)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.Integer)?.value }, SourcePreferenceValue::Integer)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> = Typed(key, defaultValue,
        { (it as? SourcePreferenceValue.FloatBits)?.bits?.let(java.lang.Float::intBitsToFloat) },
        { SourcePreferenceValue.FloatBits(java.lang.Float.floatToRawIntBits(it)) })

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.Toggle)?.value }, SourcePreferenceValue::Toggle)

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        Typed(key, defaultValue, { (it as? SourcePreferenceValue.TextSet)?.values }, SourcePreferenceValue::TextSet)

    override fun <T> getObject(
        key: String, defaultValue: T, serializer: (T) -> String, deserializer: (String) -> T,
    ): Preference<T> = Typed(key, defaultValue,
        { value -> (value as? SourcePreferenceValue.Text)?.value?.let { runCatching { deserializer(it) }.getOrNull() } },
        { SourcePreferenceValue.Text(serializer(it)) })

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
    ) : Preference<T> {
        override fun key() = key
        override fun get(): T = read(key)?.let(decode) ?: default
        override fun set(value: T) = write(key, encode(value))
        override fun isSet() = read(key)?.let(decode) != null
        override fun delete() = write(key, null)
        override fun defaultValue() = default
        override fun changes(): Flow<T> = revision.asStateFlow().map { get() }
        override fun stateIn(scope: CoroutineScope): StateFlow<T> = MutableStateFlow(get())
    }
}
