package org.skepsun.kototoro.reader.novel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream

class LocalNovelFontStoreTest {

    @get:Rule val temp = TemporaryFolder()

    private val ttf = byteArrayOf(0, 1, 0, 0, 42)
    private val otf = "OTTO-example".toByteArray()

    @Test
    fun acceptsBothSignaturesAndReplacesThePreviousFont() {
        val destination = temp.root.resolve("font")
        assertTrue(LocalNovelFontStore.replace(destination, ttf.inputStream(), ttf.size.toLong()) { true })
        assertArrayEquals(ttf, destination.readBytes())
        assertTrue(LocalNovelFontStore.replace(destination, otf.inputStream(), 64L) {
            it != destination && it.readBytes().contentEquals(otf)
        })
        assertArrayEquals(otf, destination.readBytes())
        assertEquals(listOf("font"), temp.root.list()?.toList())
    }

    @Test
    fun rejectsWrongHeaderTruncatedHeaderAndOversizeBeforeDecode() {
        val destination = temp.newFile("font").apply { writeBytes(ttf) }
        listOf("bad font".toByteArray(), byteArrayOf(0, 1, 0), otf).forEach {
            assertFalse(LocalNovelFontStore.replace(destination, it.inputStream(), 8L) {
                throw AssertionError("Invalid bytes must not reach platform decoding")
            })
            assertArrayEquals(ttf, destination.readBytes())
        }
        assertEquals(listOf("font"), temp.root.list()?.toList())
    }

    @Test
    fun rejectedDecodeAndReadErrorKeepTheLastGoodFont() {
        val destination = temp.newFile("font").apply { writeBytes(ttf) }
        assertFalse(LocalNovelFontStore.replace(destination, otf.inputStream(), 64L) { false })
        val brokenInput = object : InputStream() {
            private var index = 0
            override fun read(): Int = if (index < otf.size) otf[index++].toInt() else throw IOException("read failed")
        }
        assertFalse(LocalNovelFontStore.replace(destination, brokenInput, 64L) { true })
        assertArrayEquals(ttf, destination.readBytes())
        assertEquals(listOf("font"), temp.root.list()?.toList())
    }
}
