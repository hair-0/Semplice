package app.semplice.player

import app.semplice.player.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ListeningBufferTest {
    private fun event(round: String, elapsed: Long, day: Long = 28, hour: Int = 9, generation: Long = 0) =
        ListeningWrite(ListeningDay(round, day, "track", "Song", "", "", elapsed, if (elapsed < 30_000) 0 else 1),
            listOf(ListeningHour(day, hour, 1000)), generation)

    @Test fun burstsKeepLastCumulativeRowAndSumEveryHourlyDelta() = runBlocking {
        val queue = ListeningBuffer(capacity = 2)
        repeat(7200) { i -> queue.add(event("round", (i + 1L) * 1000, hour = i / 3600)) }
        queue.add(event("round", 1000, day = 29, hour = 0))
        val batch = withTimeout(2_000) { queue.receive() }
        assertFalse(batch.overflow)
        assertEquals(2, batch.entries.size)
        val first = batch.entries.first()
        assertEquals(7_200_000L, first.row.elapsed)
        assertEquals(1, first.row.plays)
        assertEquals(listOf(0, 1), first.pieces.map { it.hour })
        assertEquals(listOf(3_600_000L, 3_600_000L), first.pieces.map { it.elapsed })
        assertEquals(29L, batch.entries.last().row.day)
    }

    @Test fun aClearDropsOlderDeltasWhereasDisablingKeepsThem() = runBlocking {
        val queue = ListeningBuffer()
        queue.add(event("a", 1000))
        queue.add(event("a", 2000, generation = 1))
        queue.add(event("a", 3000, generation = 1).copy(pieces = emptyList()))
        queue.add(event("a", 1000)) // late event from before the clear
        val first = withTimeout(2_000) { queue.receive().entries.single() }
        assertEquals(3000L, first.row.elapsed)
        assertEquals(1L, first.generation)
        assertEquals(1000L, first.pieces.single().elapsed)
    }

    @Test fun stalledStorageIsBoundedAndTheReaderIsToldAboutOverflow() = runBlocking {
        val queue = ListeningBuffer(capacity = 35)
        repeat(37) { queue.add(event(it.toString(), 1000)) }
        val first = withTimeout(2_000) { queue.receive() }
        assertTrue(first.overflow)
        assertEquals(32, first.entries.size)
        assertEquals("2", first.entries.first().row.roundId)
        val rest = withTimeout(2_000) { queue.receive() }
        assertFalse(rest.overflow)
        assertEquals(3, rest.entries.size)
        assertEquals("36", rest.entries.last().row.roundId)
    }
}
