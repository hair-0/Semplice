package app.semplice.player

import app.semplice.player.library.BackupGrant
import app.semplice.player.library.backupName
import app.semplice.player.library.verifyBackup
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OriginalBackupTest {
    @Test fun switchingBackupFoldersNeverBorrowsMusicAccess() {
        val grant = BackupGrant(null).replacing("one", prior = 0)
        assertEquals(3, grant.owned)
        assertEquals(0, grant.musicFlags("one", 3))
        assertEquals(3, grant.musicFlags("two", 3))
        assertEquals(grant, grant.replacing("one", prior = 3))
        assertEquals(0, grant.shared("one", 3).owned)
        assertEquals(grant, grant.shared("two", 3))
        val readOnly = grant.replacing("two", prior = 1)
        assertEquals(2, readOnly.owned)
        assertEquals(1, readOnly.musicFlags("two", 3))
        assertEquals(readOnly, readOnly.replacing("two", prior = 3))
        assertEquals(0, readOnly.musicFlags("two", 2))
        assertEquals(0, grant.replacing("shared", prior = 3).owned)
    }

    @Test fun backupMustRoundTripAllBytes() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 31).toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        val length = bytes.size.toLong()
        assertTrue(verifyBackup(bytes.inputStream(), length, hash))
        assertFalse(verifyBackup(bytes.inputStream(), length - 1, hash))
        assertFalse(verifyBackup(bytes.inputStream(), length + 1, hash))
        bytes[101] = 99
        assertFalse(verifyBackup(bytes.inputStream(), length, hash))
    }

    @Test fun backupCannotBeIncludedInAnAudioScan() {
        val safe = backupName("../不/可信\n" + "声".repeat(300) + ".flac", "20261227", "123")
        assertTrue(safe.endsWith(".flac.bak"))
        assertTrue(safe.toByteArray().size < 240)
        assertFalse('/' in safe || '\n' in safe)
    }
}
