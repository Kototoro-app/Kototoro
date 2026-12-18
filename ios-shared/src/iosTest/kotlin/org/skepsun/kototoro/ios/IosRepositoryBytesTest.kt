package org.skepsun.kototoro.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class IosRepositoryBytesTest {
    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun nsData(bytes: ByteArray): NSData = bytes.usePinned {
        NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
    }

    @Test
    fun copiesEveryByteIncludingHighAndZeroValues() {
        val bytes = ByteArray(70_000) { (it * 31 + 7).toByte() }
        bytes[0] = 0; bytes[1] = 0xef.toByte(); bytes[bytes.size - 1] = -1
        assertContentEquals(bytes, nsDataBytes(nsData(bytes)))
    }

    @Test
    fun emptyDataGivesAnEmptyArray() {
        assertEquals(0, nsDataBytes(NSData()).size)
    }

    @Test
    fun copiedIndexKeepsItsTextAndBom() {
        val json = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + """{"name":"测试仓库"}""".encodeToByteArray()
        val copied = nsDataBytes(nsData(json))
        assertContentEquals(json, copied)
        assertEquals("""{"name":"测试仓库"}""", copied.copyOfRange(3, copied.size).decodeToString())
    }
}
