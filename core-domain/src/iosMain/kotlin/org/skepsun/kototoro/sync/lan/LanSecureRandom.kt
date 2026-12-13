package org.skepsun.kototoro.sync.lan

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

@OptIn(ExperimentalForeignApi::class)
internal actual fun platformLanRandomBytes(count: Int): ByteArray {
    require(count > 0)
    return ByteArray(count).also { bytes ->
        bytes.usePinned { pinned ->
            check(SecRandomCopyBytes(kSecRandomDefault, count.convert(), pinned.addressOf(0).reinterpret<UByteVar>()) == errSecSuccess)
        }
    }
}
