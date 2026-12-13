package app.semplice.player

import app.semplice.player.data.*
import app.semplice.player.design.*
import app.semplice.player.updates.InstalledVersion
import app.semplice.player.updates.StableVersion
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GammaLayoutTest {
    @Test fun upgradeKeepsOldPreferencesAndIntroducesSafeDefaults() {
        val defaults = Json.decodeFromString<VisualStyle>("{}")
        assertTrue(defaults.banner.visible && defaults.banner.automatic)
        assertEquals(0, defaults.banner.hero)
        assertTrue(defaults.tabHaptics && defaults.pinchLibrary)
        assertEquals(1, defaults.seekStyle)
        assertEquals(CoverPresentation.STATIC, CoverPresentation.entries.first())
        val old = Json.decodeFromString<VisualStyle>("""{"seekStyle":0,"songRowHeight":48}""")
        assertEquals(0, old.seekStyle)
        assertEquals(48, old.songRowHeight)
        assertTrue(old.libraryDensities.isEmpty())
        val gamma = requireNotNull(InstalledVersion.parse("0.1.7-gamma"))
        assertTrue(gamma.precedes(StableVersion(0,1,7)))
        assertFalse(gamma.precedes(StableVersion(0,1,6)))
        assertNull(StableVersion.parse("0.1.7-gamma"))
        assertNull(InstalledVersion.parse("0.1.7-beta-gamma"))
    }

    @Test fun sceneTimesUseTheLocalClockAndOnlyKnownSpriteLayoutsAreAccepted() {
        assertEquals(listOf(3,3,0,0,1,1,2,2,3,3), listOf(0,4,5,10,11,16,17,19,20,23).map(::pixelPeriod))
        val spec = SpriteSpec(1, 4, 6)
        assertTrue(spec.valid(128,128))
        assertFalse(spec.valid(127,128))
        assertFalse(spec.copy(rows = 3).valid(128,96))
        assertFalse(spec.copy(version = 2).valid(128,128))
        assertFalse(spec.copy(frames = 32).valid(8192,1024))
        assertFalse(spec.copy(fps = 0).valid(128,128))
        assertFalse(spriteFile.matches("../" + "0".repeat(64) + ".sprite"))
    }

    @Test fun pinchAndLocateRespectVisibleHeadersAndNarrowWidths() {
        assertEquals(1, songHeaders(false,false))
        assertEquals(2, songHeaders(false,true))
        assertEquals(2, songHeaders(true,false))
        assertEquals(3, songHeaders(true,true))
        for (width in listOf(100, 288, 320, 360, 414, 600, 720, 1080)) {
            val columns = songHeights.map { libraryColumns(width.toFloat(), it.toFloat()) }
            assertTrue(columns.all { it > 0 && width / it >= 96 })
            assertEquals(columns.sortedDescending(), columns)
            if (width >= 288) assertTrue(columns.first() > columns.last())
        }
        assertEquals(2, libraryColumns(320f, 65f))
    }

    @Test fun hapticsAreStableNearBoundariesAndSeekBubbleCannotSpill() {
        var current = 0
        val result = listOf(.53f,.55f,.49f,.46f,.43f,3.4f).map {
            current = pillHapticIndex(it, current, 4)
            current
        }
        assertEquals(listOf(0,1,1,1,0,3), result)
        assertEquals(0,seekBubbleLeft(300,80,-10,10))
        assertEquals(110,seekBubbleLeft(300,80,5,10))
        assertEquals(220,seekBubbleLeft(300,80,12,10))
        assertEquals(0,seekBubbleLeft(30,80,12,0))
    }
}
