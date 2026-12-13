package org.skepsun.kototoro.sync.lan

import java.security.SecureRandom

private val secureRandom = SecureRandom()

internal actual fun platformLanRandomBytes(count: Int): ByteArray =
    ByteArray(count).also(secureRandom::nextBytes)
