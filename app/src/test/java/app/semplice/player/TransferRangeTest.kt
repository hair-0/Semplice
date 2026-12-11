package app.semplice.player

import app.semplice.player.downloads.completeRangeLength
import org.junit.Assert.*
import org.junit.Test

class TransferRangeTest {
    @Test fun aPartialResponseMustContainTheEntireDeclaredObject() {
        assertEquals(100L, completeRangeLength("bytes 0-99/100", 100))
        assertEquals(100L, completeRangeLength("bytes 0-99/100", -1))
        for (bad in listOf(null, "bytes 20-99/100", "bytes 0-49/100", "bytes 0-99/*", "bytes 0-100/100",
            "bytes 0-9223372036854775807/9223372036854775808")) assertNull(completeRangeLength(bad, -1))
        assertNull(completeRangeLength("bytes 0-99/100", 99))
    }
}
