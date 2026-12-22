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
 * `@libs/aes` GCM decryption: [LNReaderAesGcm] (counter mode and the GHASH tag check) over CommonCrypto's AES block
 * cipher, which is public where GCM itself is not. A wrong tag returns null, as on Android.
 */
object CommonCryptoLNReaderCrypto : LNReaderCrypto {
    override fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray? =
        LNReaderAesGcm.decrypt(key, iv, data) { blocks -> encryptBlocks(key, blocks) }

    /** AES-ECB over whole blocks: the GCM block function E(K, ·). */
    fun encryptBlocks(key: ByteArray, blocks: ByteArray): ByteArray? {
        if (blocks.isEmpty() || blocks.size % 16 != 0) return null
        val output = ByteArray(blocks.size)
        val status = memScoped {
            val moved = alloc<size_tVar>()
            key.usePinned { k ->
                blocks.usePinned { input ->
                    output.usePinned { out ->
                        CCCrypt(kCCEncrypt, kCCAlgorithmAES, kCCOptionECBMode, k.addressOf(0), key.size.convert(), null,
                            input.addressOf(0), blocks.size.convert(), out.addressOf(0), output.size.convert(), moved.ptr)
                    }
                }
            }
        }
        return if (status == kCCSuccess) output else null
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
