package app.semplice.player.script

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ImportDocumentsTest {
    @Test fun slowProviderFailsOnlyItsOwnEntryAndDiscardsLateResults() = runBlocking {
        val reads = DocumentReads(2)
        val release = CountDownLatch(1)
        val cancelled = CompletableDeferred<Unit>()
        val second = CompletableDeferred<String>()
        try {
            val items = withTimeout(5_000) {
                inspectPackages(2) { index ->
                    if (index == 0) {
                        reads.await(150, { cancelled.complete(Unit) }) {
                            release.await(8, TimeUnit.SECONDS)
                            "stale bytes"
                        }
                        error("Late result accepted")
                    }
                    second.complete(reads.await(2_000, {}) { "next file" })
                    throw java.util.zip.ZipException("bad zip")
                }
            }
            assertEquals(listOf("slow_file", "damaged"), items.map { it.issue })
            assertEquals("next file", second.await())
            withTimeout(2_000) { cancelled.await() }
        } finally {
            release.countDown()
        }
    }

    @Test fun dismissReleasesCallerAndUnresponsiveProviderCannotQueueWorkers() = runBlocking {
        val reads = DocumentReads(1)
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        try {
            val read = async(start = CoroutineStart.UNDISPATCHED) {
                reads.await(12_000, { cancelled.complete(Unit) }) {
                    entered.complete(Unit)
                    release.await(10, TimeUnit.SECONDS)
                }
            }
            withTimeout(3_000) {
                entered.await()
                read.cancelAndJoin()
                cancelled.await()
            }
            assertTrue(read.isCancelled)
            repeat(20) {
                try {
                    reads.await(1_000, {}) { error("Started extra work") }
                    fail("Read was queued")
                } catch (_: DocumentReadTimeout) {
                    // The rejected call did not acquire the single reader slot.
                }
            }
        } finally {
            release.countDown()
        }
        withTimeout(3_000) {
            while (true) {
                try {
                    assertEquals("ok", reads.await(1_000, {}) { "ok" })
                    break
                } catch (_: DocumentReadTimeout) {
                    delay(10)
                }
            }
        }
    }

    @Test fun exceptionsReleaseTheReaderAndPreserveTheReason() = runBlocking {
        val reads = DocumentReads(1)
        try {
            reads.await(3_000, {}) { throw SecurityException("denied") }
            fail("Unexpected success")
        } catch (e: SecurityException) {
            assertEquals("uri", importFailure(e))
        }
        assertEquals(123, reads.await(3_000, {}) { 123 })
    }
}
