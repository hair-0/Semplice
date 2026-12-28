package app.semplice.player

import app.semplice.player.playback.queueRemovalRanges
import org.junit.Assert.*
import org.junit.Test

class QueueRemovalTest {
    @Test fun removesOccurrencesInReverseRunsAndRejectsStaleKeys() {
        val keys = listOf("a1", "a2", "b", "c", "d", "e")
        assertEquals(listOf(4..5, 1..2), queueRemovalRanges(keys, setOf("a2", "b", "d", "e")))
        assertNull(queueRemovalRanges(keys, setOf("a2", "missing")))
        assertNull(queueRemovalRanges(keys, emptySet()))
        assertNull(queueRemovalRanges(listOf("a", "a"), setOf("a")))
        val large = List(50_000) { it.toString() }
        assertEquals(listOf(large.indices), queueRemovalRanges(large, large.toSet()))
    }

    @Test fun everySelectionKeepsTheUnselectedOccurrencesInOrder() {
        val keys = List(9) { "entry-$it" }
        for (mask in 1 until (1 shl keys.size)) {
            val selected = keys.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.toSet()
            val live = keys.toMutableList()
            for (run in requireNotNull(queueRemovalRanges(keys, selected))) {
                live.subList(run.first, run.last + 1).clear()
            }
            assertEquals(keys.filterNot { it in selected }, live)
        }
    }
}
