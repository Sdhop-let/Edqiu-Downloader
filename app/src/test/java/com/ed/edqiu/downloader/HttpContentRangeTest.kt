package com.ed.edqiu.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpContentRangeTest {
    @Test fun parsesValidRangeAndRejectsMalformedUnknownOrOverflowedValues() {
        assertEquals(HttpContentRange(10, 19, 100), parseHttpContentRange("bytes 10-19/100"))
        assertNull(parseHttpContentRange(null))
        assertNull(parseHttpContentRange("bytes 10-19/*"))
        assertNull(parseHttpContentRange("bytes 20-19/100"))
        assertNull(parseHttpContentRange("bytes 1-9223372036854775808/9223372036854775809"))
    }

    @Test fun exactRequestedRangeIsRequiredForResume() {
        assertTrue(isExpectedContentRange("bytes 100-199/1000", 100, 199, 1000, contentLength = 100))
        assertFalse(isExpectedContentRange("bytes 100-199/1000", 100, 199, 1000, contentLength = 99))
        assertFalse(isExpectedContentRange("bytes 0-99/1000", 100, 199, 1000))
        assertFalse(isExpectedContentRange("bytes 100-198/1000", 100, 199, 1000))
        assertFalse(isExpectedContentRange("bytes 100-199/2000", 100, 199, 1000))
    }
}
