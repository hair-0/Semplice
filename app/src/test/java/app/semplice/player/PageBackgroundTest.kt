package app.semplice.player

import app.semplice.player.data.*
import app.semplice.player.design.parseSolidColor
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PageBackgroundTest {
    private val light = ThemePack.LIGHT
    private val dark = ThemePack.DARK
    private val player = StylePage.PLAYER
    private val photo = ThemeBackground("a".repeat(32) + ".png", blur = 0, visibility = 100)

    @Test fun hexColorOnlyAcceptsSixRgbDigitsAndAlwaysProducesAnOpaqueColor() {
        assertEquals(0xffabc123.toInt(), parseSolidColor(" #aBc123 "))
        assertEquals(0xffffffff.toInt(), parseSolidColor("FFFFFF"))
        assertEquals(0xff000000.toInt(), parseSolidColor("#000000"))
        for (invalid in listOf("", "#", "-23456", " #abc", "00 100", "00A99Z", "#ff123456", "０１２３４５")) {
            assertNull(invalid, parseSolidColor(invalid))
        }
    }

    @Test fun oldPresetsResolveEachPackOnceBeforeLayoutOrArtworkTintChanges() {
        for (layout in PlayerLayout.choices) for (tint in listOf(true, false)) {
            val beta = Json.decodeFromString<VisualStyle>("""{
                "playerLayout":"$layout", "artworkPalette":$tint,
                "wallpapers":{"PLAYER/DARK":{"file":"flow-meadow"}}
            }""")
            val migrated = beta.withPlayerDefaults()
            val automatic = if (layout == PlayerLayout.IMMERSIVE || tint) BackgroundSource.COVER else BackgroundSource.GLOBAL
            assertEquals(automatic, migrated.playerBackgrounds[light.name]?.source)
            assertEquals(BackgroundSource.CUSTOM, migrated.playerBackgrounds[dark.name]?.source)
            val switched = migrated.copy(playerLayout = PlayerLayout.MINIMAL, artworkPalette = !tint,
                globalWallpaper = true).withPlayerDefaults()
            assertEquals(migrated.playerBackgrounds, switched.playerBackgrounds)
            val unified = beta.copy(globalWallpaper = true).withPlayerDefaults()
            assertTrue(unified.playerBackgrounds.values.all { it.source == BackgroundSource.GLOBAL })
            assertEquals(beta.wallpapers, unified.wallpapers)
        }
    }

    @Test fun explicitSourceWorksAcrossAllLayoutsWithoutForgettingCustomFilesOrColors() {
        val base = AppSettings().snapshot()
        val draft = base.editPage(player).withImage(light, photo)
            .withSource(light, BackgroundSource.SOLID, 0x123456)
            .withSource(dark, BackgroundSource.COVER)
        for (source in BackgroundSource.entries) {
            val choice = draft.withSource(light, source)
            val restored = Json.decodeFromString<PageEdit>(Json.encodeToString(choice))
            assertEquals(choice, restored)
            val expected = when (source) {
                BackgroundSource.SOLID -> PageBackground(source, solid = 0xff123456.toInt())
                BackgroundSource.COVER -> PageBackground(source)
                BackgroundSource.CUSTOM -> PageBackground(source, photo)
                BackgroundSource.GLOBAL -> PageBackground(source, base.lightBackground, inherited = true)
            }
            for (layout in PlayerLayout.choices) for (unified in listOf(false, true)) {
                val current = base.copy(visual = base.visual.copy(playerLayout = layout, globalWallpaper = unified))
                val style = restored.applyTo(current, player)
                assertEquals(expected, style.resolvePage(player, light))
                assertEquals(expected.copy(inherited = true), style.resolvePage(StylePage.LYRICS, light))
                assertEquals(PageBackground(BackgroundSource.COVER), style.resolvePage(player, dark))
                assertEquals(photo, style.editPage(player).light)
                assertTrue(photo.file in style.files)
                assertEquals(0x123456, style.editPage(player).player[light.name]?.color)
            }
        }
        assertNull(base.editPage(player).light)
    }

    @Test fun separateLyricsOverrideOnlyTheirOwnPackAndReturnAfterUnifiedMode() {
        val original = AppSettings().snapshot()
        val active = original.editPage(player).withSource(light, BackgroundSource.COVER)
            .withSource(dark, BackgroundSource.SOLID).applyTo(original, player)
        val style = active.editPage(StylePage.LYRICS).withImage(light, photo).applyTo(active, StylePage.LYRICS)
        val own = style.copy(visual = style.visual.copy(globalWallpaper = false))
        val unified = own.copy(visual = own.visual.copy(globalWallpaper = true))
        assertEquals(PageBackground(BackgroundSource.CUSTOM, photo), own.resolvePage(StylePage.LYRICS, light))
        assertEquals(PageBackground(BackgroundSource.SOLID, inherited = true), own.resolvePage(StylePage.LYRICS, dark))
        assertEquals(PageBackground(BackgroundSource.COVER, inherited = true), unified.resolvePage(StylePage.LYRICS, light))
        assertEquals(photo, unified.editPage(StylePage.LYRICS).light)
        assertEquals(own.resolvePage(StylePage.LYRICS, light),
            unified.copy(visual = unified.visual.copy(globalWallpaper = false)).resolvePage(StylePage.LYRICS, light))
    }

    @Test fun missingCustomWallpaperFallsBackToSamePackAndKeepsUnrelatedOverrides() {
        val style = AppSettings(visual = VisualStyle(
            playerBackgrounds = mapOf("LIGHT" to PlayerBackground(BackgroundSource.CUSTOM)),
            wallpapers = mapOf("PLAYER/DARK" to photo),
            panelOpacity = -7, panelFrost = 800,
        )).snapshot()
        assertEquals(PageBackground(BackgroundSource.GLOBAL, style.lightBackground, inherited = true),
            style.resolvePage(player, light))
        assertEquals(PageBackground(BackgroundSource.CUSTOM, photo), style.resolvePage(player, dark))
        val normalized = style.visual.withPlayerDefaults()
        assertEquals(50, normalized.panelOpacity)
        assertEquals(100, normalized.panelFrost)
        assertEquals(normalized, normalized.withPlayerDefaults())
    }

    @Test fun unknownSourceKeepsTheRestOfThePresetAndTheOppositePack() {
        val style = Json.decodeFromString<VisualStyle>("""{
            "playerBackgrounds":{"LIGHT":{"source":"FUTURE_STYLE"},"DARK":{"source":"COVER"}},
            "playerLayout":"IMMERSIVE","wallpapers":{"PLAYER/LIGHT":{"file":"flow-dusk"}},"panelOpacity":76
        }""")
        val theme = AppSettings(visual = style).snapshot()
        assertEquals(BackgroundSource.GLOBAL, theme.resolvePage(player, light).source)
        assertEquals(BackgroundSource.COVER, theme.resolvePage(player, dark).source)
        assertEquals("flow-dusk", theme.editPage(player).light?.file)
        assertEquals(76, theme.visual.panelOpacity)
    }

    @Test fun queueDraftPreservesConcurrentGlobalAndFontChangesOnOtherPages() {
        val existing = mapOf("QUEUE/TITLE" to TextTuning(weight = 600), "GLOBAL/ALL" to TextTuning(weight = 500))
        val base = AppSettings(visual = VisualStyle(typeOverrides = existing)).snapshot()
        val queue = base.editPage(StylePage.QUEUE).withImage(dark, photo)
            .copy(queueOpacity = 132, fonts = mapOf("GLOBAL/ALL" to TextTuning(weight = 900)))
        val other = base.editPage(StylePage.GLOBAL).withImage(light, null).copy(queueOpacity = 12)
            .applyTo(base, StylePage.GLOBAL)
        assertEquals(85, other.visual.queueOpacity)
        val saved = queue.applyTo(other, StylePage.QUEUE)
        assertNull(saved.lightBackground)
        assertEquals(base.darkBackground, saved.darkBackground)
        assertEquals(mapOf("GLOBAL/ALL" to TextTuning(weight = 500)), saved.visual.typeOverrides)
        assertEquals(100, saved.visual.queueOpacity)
        assertEquals(photo, saved.resolvePage(StylePage.QUEUE, dark).wallpaper)
        assertEquals(85, base.visual.queueOpacity)
    }
}
