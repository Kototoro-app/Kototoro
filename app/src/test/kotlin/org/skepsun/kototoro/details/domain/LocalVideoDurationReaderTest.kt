package org.skepsun.kototoro.details.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalVideoDurationReaderTest {

    @Test
    fun onlyFileAndContentSourcesAreEligible() {
        assertTrue(isLocalVideoMetadataScheme("file"))
        assertTrue(isLocalVideoMetadataScheme("content"))
        listOf("http", "https", "zip", "rtsp", "", null).forEach {
            assertFalse(isLocalVideoMetadataScheme(it))
        }
    }

    @Test
    fun descriptorRangesAreBoundedByTheActualFile() {
        assertEquals(100L, localVideoDescriptorLength(100L, 0L, -1L))
        assertEquals(75L, localVideoDescriptorLength(100L, 25L, -1L))
        assertEquals(50L, localVideoDescriptorLength(100L, 25L, 50L))
        assertEquals(1L, localVideoDescriptorLength(Long.MAX_VALUE, Long.MAX_VALUE - 1L, 1L))
        assertNull(localVideoDescriptorLength(100L, 25L, 76L))
        assertNull(localVideoDescriptorLength(100L, 100L, -1L))
        assertNull(localVideoDescriptorLength(100L, -1L, -1L))
        assertNull(localVideoDescriptorLength(100L, 0L, 0L))
        assertNull(localVideoDescriptorLength(100L, 0L, -2L))
        assertNull(localVideoDescriptorLength(0L, 0L, -1L))
    }

    @Test
    fun malformedAndNonPositiveDurationsStayUnknown() {
        assertEquals(2_000L, parseLocalVideoDurationMillis("2000"))
        listOf(null, "", "NaN", "1.5", "9223372036854775808", "0", "-1").forEach {
            assertNull(parseLocalVideoDurationMillis(it))
        }
    }
}
