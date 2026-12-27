package app.semplice.player

import app.semplice.player.data.LocalLog
import java.io.File
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalLogTest {
    @get:Rule val temp = TemporaryFolder()
    private val sample = "2026-01-02T03:04:05.123Z playback TEST\n"

    @Test fun rejectsFreeFormTextAndConcurrentWritersKeepWholeEvents() {
        val log = LocalLog(temp.root)
        runBlocking {
            log.event("name/artist", "full_url")
            log.event("tag", "id\nnext")
            log.event("log", "x".repeat(81))
            repeat(80) { index -> launch { LocalLog(temp.root).event("updates", "event_$index") } }
        }
        val snapshot = runBlocking { log.read() }
        assertFalse(snapshot.incomplete)
        assertEquals(80, snapshot.entries.size)
        assertEquals((0 until 80).map { "event_$it" }.toSet(), snapshot.entries.map { it.code }.toSet())
        assertTrue(snapshot.entries.all { it.module == "updates" && it.time.endsWith('Z') })
    }

    @Test fun boundsLegacyFilesAndIgnoresBrokenLinesAcrossRotation() = runBlocking {
        val unrelated = temp.newFile("notes.txt")
        val log = LocalLog(temp.root)
        val active = temp.newFile("events-0.log")
        active.writeText(sample.repeat(20_000) + "bad line\n")
        log.event("tags", "written")
        val read = log.read()
        assertTrue(read.incomplete)
        assertTrue(read.entries.size in 1..8_000)
        assertEquals("TEST", read.entries.first().code)
        assertEquals("written", read.entries.last().code)
        log.clear()
        assertTrue(log.read().entries.isEmpty())
        assertTrue(unrelated.exists())
    }

    @Test fun failedRotationDoesNotGrowFilesAndClearingReportsFailure() {
        val log = LocalLog(temp.root)
        val blocked = temp.newFolder("events-2.log")
        val old = temp.newFile("events-0.log")
        old.writeText(sample.repeat(7_000))
        val size = old.length()
        runBlocking { log.event("tags", "written") }
        assertEquals(size, old.length())
        assertThrows(IOException::class.java) { runBlocking { log.clear() } }
        assertTrue(blocked.isDirectory)
        assertFalse(old.exists())
    }
}
