package app.semplice.player

import app.semplice.player.design.togglePluginSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginSelectionTest {
    @Test fun selectsOnlyWholePagesAndPreservesEarlierPicksInOrder() {
        val picked = linkedSetOf("a", "c")
        val page = linkedSetOf("a", "b", "d")
        val combined = requireNotNull(togglePluginSelection(picked, page))
        assertEquals(listOf("a", "c", "b", "d"), combined.toList())
        assertEquals(setOf("c"), togglePluginSelection(combined, page))
        assertEquals(setOf("a", "c"), picked)
    }

    @Test fun exceedingTheLimitNeverSilentlyChoosesOnlyPartOfAPage() {
        val picked = (1..499).map(Int::toString).toSet()
        assertNull(togglePluginSelection(picked, setOf("499", "500", "501")))
        val full = requireNotNull(togglePluginSelection(picked, setOf("499", "500")))
        assertEquals(500, full.size)
        assertNull(togglePluginSelection(full, setOf("501")))
        assertEquals(picked, togglePluginSelection(full, setOf("500")))
    }
}
