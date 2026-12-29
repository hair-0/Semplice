package app.semplice.player.downloads

import java.io.IOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DownloadStorageTest {
    @Test fun writeFlushCloseAndPermissionFailuresAreLocal() {
        val bad = DownloadSink(object : OutputStream() {
            override fun write(b: Int) { throw IOException("space") }
            override fun flush() { throw IOException("sync") }
            override fun close() { throw IOException("close") }
        })
        val operations = listOf<() -> Unit>(
            { bad.write(byteArrayOf(1, 2)) }, { bad.write(1) }, { bad.flush() }, { bad.close() },
            { storageStep { throw SecurityException("denied") } },
        )
        for (fail in operations) {
            val error = runCatching(fail).exceptionOrNull() as DownloadFailure
            assertEquals(DownloadError.STORAGE, error.kind)
        }
    }

    @Test fun cancellationSourceFailureAndSpecificErrorsRetainTheirTypes() {
        val cancelled = CancellationException("cancelled")
        val invalid = DownloadFailure(DownloadError.INVALID_AUDIO)
        assertSame(cancelled, runCatching { storageStep { throw cancelled } }.exceptionOrNull())
        assertSame(invalid, runCatching { storageStep { throw invalid } }.exceptionOrNull())
        val timeout = SocketTimeoutException("read")
        val badClose = DownloadSink(object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun close() { throw IOException("close") }
        })
        assertSame(timeout, runCatching { badClose.buffered().use { throw timeout } }.exceptionOrNull())
    }
}
