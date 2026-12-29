package app.semplice.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.datastore.preferences.core.*
import app.semplice.player.data.*
import app.semplice.player.design.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class EpsilonVisualTest {
    @Test fun zetaDefaultsOnlyInitializeFreshDevices() = runTest {
        val defaults = AppSettings()
        val visual = defaults.visual
        assertEquals("crimson", visual.english)
        assertEquals("lxgw", visual.chinese)
        assertEquals("script", visual.numbers)
        assertEquals(95, defaults.fontPercent)
        assertTrue(defaults.showHistoryShortcut && defaults.showDownloadsShortcut && visual.inlineShortcuts)
        assertTrue(visual.gridLibrary.isEmpty())
        assertFalse(visual.banner.visible)
        assertTrue(visual.globalWallpaper)
        assertEquals(SurfaceMaterial.LIQUID, defaults.material)
        for (pack in ThemePack.entries) {
            val wall = requireNotNull(defaults.background(pack))
            assertEquals(if (pack == ThemePack.DARK) "flow-ocean" else "flow-orchid", wall.file)
            for (home in HomeCard.entries) assertEquals(CardTuning(25, 60, SurfaceMaterial.LIQUID),
                visual.card(home, defaults.corners.radius, wall.surfaceOpacity))
        }
        val key = stringPreferencesKey("visual_style")
        val background = stringPreferencesKey("theme_background_light")
        val order = stringPreferencesKey("library_category_order")
        val presets = stringPreferencesKey("theme_presets")
        val source = booleanPreferencesKey("youtube_enabled")
        val history = booleanPreferencesKey("songs_history_shortcut")
        val scale = intPreferencesKey("app_font_percent")
        val previous = mutablePreferencesOf(key to "{}", background to "flow-ocean,5,66,85", scale to 130,
            presets to "[saved]", source to true, order to "ARTISTS", history to false)
        val old = ZetaDefaults.migrate(previous)
        assertFalse(ZetaDefaults.shouldMigrate(old))
        for ((k, v) in previous.asMap()) assertEquals(v, old.asMap()[k])
        val result = ZetaDefaults.migrate(emptyPreferences())
        assertEquals(visual, Json.decodeFromString<VisualStyle>(requireNotNull(result[key])))
        assertEquals(epsilonWallpaper, decodeBackground(result[background]))
        assertEquals(95, result[scale])
        assertEquals(PlayerLayout.IMMERSIVE, visual.playerLayout)
        assertTrue(visual.vinylCover && visual.vinylSpectrum)
        assertEquals(SpectrumStyle.BARS, visual.spectrumStyle)
        assertEquals("ALBUMS,FAVORITES,ARTISTS,FOLDERS,PLAYLISTS,DOWNLOADS", result[order])
        assertEquals("DOWNLOADS", result[stringPreferencesKey("library_hidden_categories")])
        assertEquals("BILIBILI,YOUTUBE,LYRICS,AI,BATCH,STATS,AI_STATS", result[stringPreferencesKey("discover_modules")])
        val reset = old.toMutablePreferences().also { ZetaDefaults.applyAppearance(it) }
        assertEquals("[saved]", reset[presets])
        assertEquals(true, reset[source])
        assertNull(reset[history])
        assertFalse(ZetaDefaults.shouldMigrate(reset))
        assertTrue(requireNotNull(app.semplice.player.updates.InstalledVersion.parse("0.1.7-zeta"))
            .precedes(app.semplice.player.updates.StableVersion(0,1,7)))
    }

    @Test fun unifiedWallpaperMasksEveryPageWithoutForgettingIt() {
        val framed = requireNotNull(decodeBackground("flow-ocean,0,70,60,100,CUSTOM,10000,0,320"))
        assertEquals(ThemeBackground("flow-ocean", 0, 70, 60, 100, WallpaperFit.CUSTOM, 10_000, 0, 320), framed)
        val base = AppSettings()
        val settings = base.copy(visual = base.visual.copy(
            playerLayout = app.semplice.player.data.PlayerLayout.CLASSIC,
            wallpapers = StylePage.entries.associate { "$it/LIGHT" to framed }
        ))
        val separate = settings.copy(visual = settings.visual.copy(globalWallpaper = false))
        for (page in StylePage.entries) {
            assertEquals(epsilonWallpaper, settings.background(ThemePack.LIGHT, page))
            assertEquals(base.darkBackground, separate.background(ThemePack.DARK, page))
            assertEquals(if (page == StylePage.GLOBAL) epsilonWallpaper else framed,
                separate.background(ThemePack.LIGHT, page))
        }
        assertEquals(epsilonWallpaper, decodeBackground("flow-orchid,0,70,60"))
        assertEquals(epsilonWallpaper, decodeBackground("flow-orchid,0,70,60,100"))
        assertNull(decodeBackground("flow-orchid,0,70,60,100,CUSTOM,1,2"))
    }

    @Test fun wallpaperFitKeepsAspectAndCustomFocusScalesWithTheViewport() {
        fun place(fit: WallpaperFit) = wallpaperFrame(epsilonWallpaper.copy(fit = fit), 200, 100, 100f, 200f)
        assertEquals(WallpaperFrame(1f, 1f, 0f, 0f), place(WallpaperFit.STRETCH))
        assertEquals(WallpaperFrame(4f, 1f, 0f, 0f), place(WallpaperFit.CROP))
        assertEquals(WallpaperFrame(1f, .25f, 0f, 0f), place(WallpaperFit.FIT))
        assertEquals(place(WallpaperFit.FIT), place(WallpaperFit.EXTEND))
        val manual = epsilonWallpaper.copy(fit = WallpaperFit.CUSTOM)
        val dragged = adjustFrame(manual, 1f, 75f, -10f, 200, 100, 100, 200)
        assertEquals(2_500, dragged.focusX)
        assertEquals(5_000, dragged.focusY)
        assertEquals(150f, wallpaperFrame(dragged, 200, 100, 200f, 400f).x, .01f)
        val pinch = adjustFrame(manual, 2f, 0f, 0f, 100, 100, 100, 100, pivotX = 25f, pivotY = 75f)
        val frame = wallpaperFrame(pinch, 100, 100, 100f, 100f)
        assertEquals(25f, frame.x, .01f)
        assertEquals(-25f, frame.y, .01f)
        val zoom = adjustFrame(dragged, 8f, 5000f, -5000f, 200, 100, 100, 200)
        assertEquals(400, zoom.zoom)
        assertEquals(0, zoom.focusX)
        assertEquals(10_000, zoom.focusY)
        assertEquals(manual, adjustFrame(manual, Float.NaN, 1f, 2f, 200, 100, 100, 200))
        assertEquals(manual, adjustFrame(manual, 2f, 1f, 2f, 200, 100, 0, 0))
    }

    @Test fun startPageAndLayoutChoicesDoNotChangeOtherPreferences() {
        assertEquals(Tab.Songs, initialTab(StartPage.SONGS, "Settings"))
        assertEquals(Tab.Library, initialTab(StartPage.LIBRARY, "Search"))
        assertEquals(Tab.Search, initialTab(StartPage.EXPLORE, null))
        assertEquals(Tab.Settings, initialTab(StartPage.SETTINGS, null))
        assertEquals(Tab.Library, initialTab(StartPage.LAST, "Library"))
        assertEquals(Tab.Songs, initialTab(StartPage.LAST, "missing"))
        val style = VisualStyle(staticSpectrum = false, vinylSpectrum = true)
        val vinyl = style.copy(playerLayout = PlayerLayout.VINYL)
        assertTrue(vinyl.vinylCover && vinyl.spectrumEnabled)
        assertFalse(vinyl.copy(playerLayout = PlayerLayout.MINIMAL).vinylCover)
        assertFalse(vinyl.copy(playerLayout = PlayerLayout.IMMERSIVE).spectrumEnabled)
        assertEquals(style, vinyl.copy(playerLayout = PlayerLayout.CLASSIC))
    }

    @Test fun stylusReturnsToRestOnPauseAndFollowsTheGroove() {
        assertEquals(stylusAngle(0f, 0f), stylusAngle(.9f, 0f))
        assertTrue(stylusAngle(.1f, 1f) < stylusAngle(.9f, 1f))
        assertEquals(stylusAngle(1f, 1f), stylusAngle(1.5f, 1.2f))
        assertEquals(stylusAngle(0f, 0f), stylusAngle(-1f, -.1f))
    }

    @Test fun transparentGlyphsRemainReadableWithoutBlackDiscs() {
        for (light in listOf(false, true)) for (mode in ContrastMode.entries) {
            val bound = wallpaperLimit(light, mode)
            val extreme = if (light) 1f else 0f
            val minimum = if (mode == ContrastMode.HIGH) 4.5f else 3f
            for (ink in listOf(Color.White, Color.Black, Color.Blue, Color(0xFF6872E3), Color(0xFFEFAE1A))) {
                val glyph = readableGlyph(ink, light, mode)
                assertTrue(contrastRatio(glyph.luminance(), bound) >= minimum)
                assertTrue(contrastRatio(glyph.luminance(), extreme) >= minimum)
            }
        }
    }

    @Test fun skyAndHolidayFallbacksAreIndependentOfNetworkAndPlayback() {
        assertEquals(StageSky.CLEAR, stageSky("clearsky_day"))
        assertEquals(StageSky.CLOUDS, stageSky("partlycloudy_night"))
        assertEquals(StageSky.RAIN, stageSky("heavyrainshowers_day"))
        assertEquals(StageSky.SNOW, stageSky("lightsleet"))
        assertEquals(StageSky.STORM, stageSky("heavysnowandthunder"))
        assertEquals(StageSky.LOCAL, stageSky("unrecognized"))
        assertTrue(stageHoliday(1, 1))
        assertFalse(stageHoliday(1, 2))
    }
}
