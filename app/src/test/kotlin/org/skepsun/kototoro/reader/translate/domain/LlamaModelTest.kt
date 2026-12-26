package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LlamaModelTest {
    @Test
    fun `only fast cores are used`() {
        // Snapdragon 8 Elite, Snapdragon 8 Gen 2, and four fast with four slow cores
        assertEquals(6, LlamaModel.threadCount(List(6) { 3_532_800L } + List(2) { 4_320_000L }))
        assertEquals(5, LlamaModel.threadCount(List(3) { 2_016_000L } + List(4) { 2_803_200L } + 3_187_200L))
        assertEquals(4, LlamaModel.threadCount(List(4) { 1_800_000L } + List(4) { 2_800_000L }))
        assertEquals(2, LlamaModel.threadCount(List(7) { 1_800_000L } + 3_000_000L))
        assertEquals(4, LlamaModel.threadCount(emptyList()))
    }
}
