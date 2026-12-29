package app.semplice.player.data

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifiedExportTest {
    private val payload = ByteArray(144_889) { (it * 43).toByte() }
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test fun verifiesAcrossShortReadsAndBufferBoundaries() {
        val reader = object : ByteArrayInputStream(payload) {
            override fun read(buffer: ByteArray, off: Int, len: Int) = super.read(buffer, off, minOf(37, len))
        }
        assertTrue(reader.matchesExport(payload.size.toLong(), digest(payload)))
        assertTrue(byteArrayOf().inputStream().matchesExport(0, digest(byteArrayOf())))
    }

    @Test fun rejectsTruncatedAppendedAndEqualLengthCorruptData() {
        val expected = digest(payload)
        val size = payload.size.toLong()
        assertFalse(payload.copyOf(payload.size - 1).inputStream().matchesExport(size, expected))
        assertFalse(payload.copyOf(payload.size + 1).inputStream().matchesExport(size, expected))
        val changed = payload.clone().apply { this[lastIndex] = (this[lastIndex] + 1).toByte() }
        assertFalse(changed.inputStream().matchesExport(size, expected))
        assertFalse(byteArrayOf().inputStream().matchesExport(-1, digest(byteArrayOf())))
    }

    @Test(timeout = 1000) fun invalidZeroByteReadDoesNotSpin() {
        val reader = object : ByteArrayInputStream(payload) {
            override fun read(buffer: ByteArray, off: Int, len: Int) = 0
        }
        assertFalse(reader.matchesExport(payload.size.toLong(), digest(payload)))
    }
}
