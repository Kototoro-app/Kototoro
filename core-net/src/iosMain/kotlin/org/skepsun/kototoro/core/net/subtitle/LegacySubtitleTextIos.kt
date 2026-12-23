@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.core.net.subtitle

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import platform.CoreFoundation.CFStringConvertIANACharSetNameToEncoding
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFStringEncodingInvalidId
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.create

internal actual fun decodeLegacySubtitleText(bytes: ByteArray, encoding: String): String? {
    val name = CFStringCreateWithCString(null, encoding, kCFStringEncodingUTF8) ?: return null
    val cfEncoding = try {
        CFStringConvertIANACharSetNameToEncoding(name)
    } finally {
        CFRelease(name)
    }
    if (cfEncoding == kCFStringEncodingInvalidId || bytes.isEmpty()) return null
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    return NSString.create(data = data, encoding = CFStringConvertEncodingToNSStringEncoding(cfEncoding))?.toString()
}
