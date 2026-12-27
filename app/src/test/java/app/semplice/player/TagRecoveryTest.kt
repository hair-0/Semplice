package app.semplice.player

import app.semplice.player.library.matchesInterruptedWrite
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TagRecoveryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyAContiguousEditedPrefixWithTheOriginalTailCanBeRestored() {
        val original = temp.newFile()
        val edited = temp.newFile()
        for (old in listOf("00010", "111", "010001"))
            for (replacement in listOf("110", "10001", "1111101")) {
                original.writeText(old)
                edited.writeText(replacement)
                val known = (1..replacement.length).map { n -> replacement.take(n) + old.drop(n) }.toSet() - old
                // All possible short files, including truncated, extended, unchanged and interleaved writes.
                for (length in 0..8) for (pattern in 0 until (1 shl length)) {
                    val live = pattern.toString(2).padStart(length, '0').takeLast(length)
                    assertEquals("$old -> $replacement, observed $live", live in known,
                        matchesInterruptedWrite(live.byteInputStream(), original, edited))
                }
            }
    }

    @Test fun handlesShortReadsAndChunkBoundariesButRejectsMissingInput() {
        val before = ByteArray(150_012) { (it % 251).toByte() }
        val after = ByteArray(170_005) { (3 + it % 251).toByte() }
        val original = temp.newFile().apply { writeBytes(before) }
        val edited = temp.newFile().apply { writeBytes(after) }
        val partial = after.copyInto(before.clone(), endIndex = 65_537)
        val shortReads = object : ByteArrayInputStream(partial) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 127))
        }
        assertTrue(matchesInterruptedWrite(shortReads, original, edited))
        assertFalse(matchesInterruptedWrite(partial.copyOf(90_000).inputStream(), original, edited))
        assertTrue(matchesInterruptedWrite(after.copyOf(166_000).inputStream(), original, edited))
        partial[130_000]++
        assertFalse(matchesInterruptedWrite(partial.inputStream(), original, edited))
        assertFalse(matchesInterruptedWrite(stalledReader(), original, edited))
        assertFalse(matchesInterruptedWrite(after.inputStream(), File(temp.root, "absent"), edited))
    }

    private fun stalledReader() = object : ByteArrayInputStream(ByteArray(0)) {
        override fun read(b: ByteArray, off: Int, len: Int) = 0
    }
}
