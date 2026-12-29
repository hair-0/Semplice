package app.semplice.player

import app.semplice.player.data.*
import app.semplice.player.design.albumCover
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeAlbumTest {
    @Test fun albumUsesActivePageOverridesForEachPackAndIgnoresHiddenImages() {
        val style = VisualStyle(wallpapers = mapOf(
            "QUEUE/LIGHT" to ThemeBackground("flow-ocean"),
            "LIBRARY/DARK" to ThemeBackground("flow-orchid"),
            "PLAYER/DARK" to ThemeBackground("flow-meadow")),
            playerBackgrounds = mapOf("DARK" to PlayerBackground(BackgroundSource.GLOBAL)))
        val separate = AppSettings(visual = style).snapshot()
        assertEquals(StylePage.QUEUE, separate.albumCover(ThemePack.LIGHT))
        assertEquals(StylePage.LIBRARY, separate.albumCover(ThemePack.DARK))
        val unified = separate.copy(visual = style.copy(globalWallpaper = true))
        assertEquals(StylePage.SONGS, unified.albumCover(ThemePack.DARK))
        val player = unified.editPage(StylePage.PLAYER)
            .withSource(ThemePack.DARK, BackgroundSource.CUSTOM).applyTo(unified, StylePage.PLAYER)
        assertEquals(StylePage.PLAYER, player.albumCover(ThemePack.DARK))
    }
}
