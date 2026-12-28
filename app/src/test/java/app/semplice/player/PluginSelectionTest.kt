package app.semplice.player

import androidx.compose.ui.state.ToggleableState
import app.semplice.player.design.PluginSelectionDefaults
import app.semplice.player.design.lyricSelectionWindow
import app.semplice.player.design.selectionState
import app.semplice.player.design.togglePluginSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginSelectionTest {
    @Test fun initialDefaultsRespectScopesRefreshExplicitSelectionsAndLimits() {
        val defaults = PluginSelectionDefaults(false)
        val page = setOf("a", "b")
        assertEquals(page, defaults.page(emptySet(), page, "lyrics"))
        assertEquals(setOf("b"), defaults.page(setOf("b"), page, "lyrics"))
        assertEquals(emptySet<String>(), defaults.page(emptySet(), page, "lyrics"))
        assertEquals(setOf("c"), defaults.page(emptySet(), setOf("c"), "lyrics"))
        assertEquals(page, defaults.page(setOf("c"), page, "covers"))
        assertEquals(page, defaults.page(page, (0..500).map(Int::toString).toSet(), "covers"))
        assertEquals(true, defaults.overflow)
        assertEquals(setOf("z"), PluginSelectionDefaults(true).page(setOf("z"), page, ""))
    }

    @Test fun triStateAndBoundedLyricSelectionArePredictable() {
        assertEquals(ToggleableState.Off, selectionState(0, 0))
        assertEquals(ToggleableState.Off, selectionState(0, 6))
        assertEquals(ToggleableState.Indeterminate, selectionState(2, 6))
        assertEquals(ToggleableState.On, selectionState(6, 6))
        val rows = (0..30 step 2).toList()
        assertEquals(rows.takeLast(8).toSet(), lyricSelectionWindow(rows, 28))
        assertEquals(rows.take(8).toSet(), lyricSelectionWindow(rows, 7))
        assertEquals(rows.take(2).toSet(), lyricSelectionWindow(rows.take(2), 2))
        assertEquals(emptySet<Int>(), lyricSelectionWindow(emptyList(), 0))
    }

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
