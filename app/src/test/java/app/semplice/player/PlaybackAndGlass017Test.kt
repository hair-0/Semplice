package app.semplice.player

import androidx.compose.ui.geometry.Offset
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.contrastRatio
import app.semplice.player.design.screenDown
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PlaybackAndGlass017Test {
    @Test fun rotatedScreenUsesTheSamePhysicalDownDirection() {
        assertEquals(Offset(-.5f, .25f), screenDown(.5f, .25f, 0))
        assertEquals(Offset(.25f, .5f), screenDown(.5f, .25f, 1))
        assertEquals(Offset(.5f, -.25f), screenDown(.5f, .25f, 2))
        assertEquals(Offset(-.25f, -.5f), screenDown(.5f, .25f, 3))
    }

    @Test fun oldThemesGainReadableMotionAndIndependentDefaults() {
        val visual = Json.decodeFromString<VisualStyle>("""{"lyricsScale":120}""")
        assertTrue(visual.glassGravity)
        assertEquals(65, visual.songRowHeight)
        assertTrue(visual.pinchSongRows)
        assertEquals(120, visual.lyricsScale)
        assertTrue(contrastRatio(.178f, 1f) >= 4.5f)
        assertTrue(contrastRatio(.19f, 0f) >= 4.5f)
    }
}
