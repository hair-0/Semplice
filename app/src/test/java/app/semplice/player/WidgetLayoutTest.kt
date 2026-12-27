package app.semplice.player

import app.semplice.player.widget.WidgetVariants
import app.semplice.player.widget.widgetForSpace
import org.junit.Assert.*
import org.junit.Test

class WidgetLayoutTest {
    @Test fun narrowSingleRowKeepsOnlyPlayAndSettingsAndTallNarrowModesNeedNoClock() {
        for (preferred in 0..5) {
            val tiny = widgetForSpace(90, 50, preferred)
            assertEquals(1, tiny.kind)
            assertFalse(tiny.showTrackNavigation)
            assertFalse(tiny.showsProgress)
            assertTrue(widgetForSpace(188, 50, preferred).showTrackNavigation)
            val portrait = widgetForSpace(120, 120, preferred)
            val variants = WidgetVariants(portrait, tiny)
            assertFalse(variants.needsLyrics)
            assertFalse(variants.showsProgress)
        }
    }

    @Test fun largeTextAndLandscapeFitWithoutLosingThePreferredMode() {
        val large = widgetForSpace(250, 110, 4, 2f)
        assertEquals(4, large.kind)
        assertFalse(large.artist)
        assertTrue(widgetForSpace(250, 140, 4, 2f).artist)
        assertEquals(4, widgetForSpace(260, 175, 3, 1.5f).kind)
        assertEquals(3, widgetForSpace(260, 210, 3, 1.5f).kind)
        assertEquals(4, widgetForSpace(260, 230, 5, 1.5f).kind)
        val variants = WidgetVariants(widgetForSpace(260, 320, 5, 1.5f), widgetForSpace(480, 62, 5))
        assertTrue(variants.showsProgress)
        assertTrue(variants.needsLyrics)
        assertEquals(1, variants.landscape.kind)
    }
}
