@file:OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.lnreader

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import platform.CoreFoundation.CFStringConvertIANACharSetNameToEncoding
import platform.CoreFoundation.kCFStringEncodingInvalidId
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Foundation.dataWithBytes
import platform.posix.size_tVar

/** Text in an IANA-named charset through Foundation's converters (GBK, Big5, Shift_JIS, windows-125x, ...). */
fun decodeWithFoundation(bytes: ByteArray, charset: String): String? {
    val name = CFStringCreateWithCString(null, charset, kCFStringEncodingUTF8) ?: return null
    val encoding = try {
        CFStringConvertIANACharSetNameToEncoding(name)
    } finally {
        CFRelease(name)
    }
    if (encoding == kCFStringEncodingInvalidId) return null
    val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.convert()) }
    return NSString.create(data = data, encoding = CFStringConvertEncodingToNSStringEncoding(encoding))?.toString()
}

/**
 * `@libs/aes` GCM decryption: the counter-mode keystream from CommonCrypto's AES block cipher. The 128-bit tag is
 * dropped without verification (CommonCrypto has no public GCM), so tampered data is not detected; only 96-bit IVs,
 * the size plugins use, are supported.
 */
object CommonCryptoLNReaderCrypto : LNReaderCrypto {
    override fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray? {
        if (iv.size != 12 || data.size < 16 || key.size !in setOf(16, 24, 32)) return null
        val cipher = data.copyOfRange(0, data.size - 16)
        val blocks = (cipher.size + 15) / 16
        val counters = ByteArray(blocks * 16)
        for (block in 0 until blocks) {
            iv.copyInto(counters, block * 16)
            val counter = block + 2 // J0 = IV || 1; the first data block uses inc32(J0)
            counters[block * 16 + 12] = (counter ushr 24).toByte()
            counters[block * 16 + 13] = (counter ushr 16).toByte()
            counters[block * 16 + 14] = (counter ushr 8).toByte()
            counters[block * 16 + 15] = counter.toByte()
        }
        if (blocks == 0) return ByteArray(0)
        val stream = ByteArray(counters.size)
        val status = memScoped {
            val moved = alloc<size_tVar>()
            key.usePinned { k ->
                counters.usePinned { input ->
                    stream.usePinned { output ->
                        CCCrypt(kCCEncrypt, kCCAlgorithmAES, kCCOptionECBMode, k.addressOf(0), key.size.convert(), null,
                            input.addressOf(0), counters.size.convert(), output.addressOf(0), stream.size.convert(), moved.ptr)
                    }
                }
            }
        }
        if (status != kCCSuccess) return null
        return ByteArray(cipher.size) { (cipher[it].toInt() xor stream[it].toInt()).toByte() }
    }
}

/**
 * `@libs/storage` in the app's user defaults, under Android's key layout (`<pluginId>_DB_<key>`) with a prefix of
 * its own so the keys stay apart from the app's other settings.
 */
class UserDefaultsLNReaderStorage(private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults) : LNReaderStorage {
    override fun get(pluginId: String, key: String): String? = defaults.stringForKey(PREFIX + storageKey(pluginId, key))
    override fun set(pluginId: String, key: String, item: String) = defaults.setObject(item, PREFIX + storageKey(pluginId, key))
    override fun delete(pluginId: String, key: String) = defaults.removeObjectForKey(PREFIX + storageKey(pluginId, key))
    override fun keys(pluginId: String): List<String> {
        val prefix = PREFIX + storageKey(pluginId, "")
        return defaults.dictionaryRepresentation().keys.mapNotNull { (it as? String)?.takeIf { key -> key.startsWith(prefix) } }
            .map { it.removePrefix(prefix) }
    }

    /** Every stored value of [pluginId] goes, e.g. when the plugin is uninstalled. */
    fun clear(pluginId: String) = keys(pluginId).forEach { delete(pluginId, it) }

    private companion object {
        const val PREFIX = "lnreader_plugin_storage."
    }
}
