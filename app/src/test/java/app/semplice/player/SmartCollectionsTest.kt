package app.semplice.player

import app.semplice.player.data.*
import app.semplice.player.playback.planQueue
import app.semplice.player.playback.validate
import org.junit.Assert.*
import org.junit.Test

class SmartCollectionsTest {
    private val saved = QueueSet("u", "Focus", 2, 1234, true, 2, 123L)
    private val members = listOf("x", "y", "x", "z").mapIndexed { index, id ->
        QueueMember("u", index, id, listOf(3, 2, 1, 0)[index])
    }

    @Test fun duplicateEntriesRetainCurrentOccurrenceAndActualOrder() {
        val restored = requireNotNull(planQueue(saved, members, setOf("x", "y", "z")))
        assertEquals(listOf(0, 1, 2, 3), restored.positions)
        assertEquals(2, restored.current)
        assertEquals(listOf(3, 2, 1, 0), restored.order)
        assertEquals(1234L, restored.atMs)
    }

    @Test fun skippingUnavailableCurrentUsesNextShuffleEntryAndResetsTime() {
        val restored = requireNotNull(planQueue(saved, members, setOf("y", "z")))
        assertEquals(listOf(1, 3), restored.positions)
        assertEquals(listOf(1, 0), restored.order)
        assertEquals(0, restored.current)
        assertEquals(0L, restored.atMs)
        assertNull(planQueue(saved, members, emptySet()))
    }

    @Test fun importedQueuesAndRulesMustPassBounds() {
        assertTrue(runCatching { saved.validate(members.map { it.copy(playOrder = 0) }) }.isFailure)
        assertTrue(runCatching { saved.copy(current = 5).validate(members) }.isFailure)
        assertTrue(runCatching { saved.copy(atMs = Long.MAX_VALUE).validate(members) }.isFailure)
        assertTrue(runCatching { saved.copy(shuffle = false).validate(members) }.isFailure)
        saved.copy(shuffle = false).validate(members.map { it.copy(playOrder = it.position) })
        assertTrue(runCatching { saved.validate(members.reversed()) }.isFailure)
        assertTrue(runCatching { SmartRule("a", "Demo", minYear = 2021, maxYear = 2020).validate() }.isFailure)
        assertTrue(runCatching { SmartRule("a", "Demo", language = "bad|tag").validate() }.isFailure)
        SmartRule("a", "Demo", language = "zh-Hant", favorites = true, minYear = 1950).validate()
    }

    @Test fun localMixIsStableDiverseAndDoesNotRepeatSmallLibraries() {
        val pool = List(200) { i -> MixCandidate(i.toString(), "artist "+(i%20), i%7 == 0, i%12L, 100) }
        val today = dailyPicks(pool, 300)
        assertEquals(24, today.distinctBy { it.id }.size)
        assertEquals(today, dailyPicks(pool, 300))
        assertNotEquals(today, dailyPicks(pool, 301))
        assertTrue(today.map { pool[it.id.toInt()].artist }.groupingBy { it }.eachCount().values.max() <= 2)
        assertEquals(3, dailyPicks(pool.take(3) + pool.take(3), 300).size)
        assertTrue(dailyPicks(emptyList(), 300).isEmpty())
    }
}
