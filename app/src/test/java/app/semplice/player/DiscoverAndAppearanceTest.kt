package app.semplice.player

import androidx.compose.ui.text.font.FontFamily
import app.semplice.player.data.*
import app.semplice.player.design.PluginLayout
import app.semplice.player.design.styledScripts
import app.semplice.player.library.LibraryCategory
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DiscoverAndAppearanceTest {
    @Test fun pluginListsShareOrderAcrossRestartsAndRetainHiddenAndPinnedChoices() {
        val layout = PluginLayout(listOf("z", "b", "gone", "a", "b"), setOf("b"))
        val installed = listOf("y", "a", "z", "c", "b")
        val pinned = setOf("y", "a")
        val manager = layout.arrange(installed.toSet(), pinned)
        assertEquals(listOf("a", "y", "z", "b", "c"), manager)
        val visible = layout.arrange(installed.reversed().toSet())
            .filterNot { it in layout.hidden }.sortedByDescending { it in pinned }
        assertEquals(manager - layout.hidden, visible)
        assertEquals(emptyList<String>(), layout.arrange(emptySet(), pinned))
    }

    @Test fun newAndOlderSettingsDefaultToListsAndRetainExplicitGridChoices() {
        for (style in listOf(AppSettings().visual,
            Json.decodeFromString<VisualStyle>("""{"coverRadius":8}"""))) {
            assertTrue(style.inlineShortcuts)
            assertTrue(style.gridLibrary.isEmpty())
        }
        val chosen = Json.decodeFromString<VisualStyle>("""{"inlineShortcuts":true,"gridLibrary":["ALBUMS"]}""")
        assertTrue(chosen.inlineShortcuts)
        assertEquals(setOf("ALBUMS"), chosen.gridLibrary)
        assertEquals(chosen, Json.decodeFromString<VisualStyle>(Json.encodeToString(chosen)))
    }

    @Test fun oldPresetsAndIndividualCardsKeepTheirInheritedValues() {
        val legacy = Json.decodeFromString<ThemeAppearance>("""{"glass":false,"theme":"SYSTEM","dayTheme":"LIGHT","nightTheme":"DARK","accent":"BLUE","corners":"SMALL"}""")
        assertFalse(legacy.visual.inlineShortcuts)
        assertTrue(legacy.visual.gridLibrary.isEmpty())
        assertEquals("script", legacy.visual.numbers)
        assertEquals(8, legacy.visual.card(null, legacy.corners.radius, 70).radius)
        assertEquals(LibraryCategory.ALBUMS, AppSettings().defaultLibrary)
        val style = VisualStyle(cards = CardTuning(18, 65, SurfaceMaterial.FROSTED),
            history = CardTuning(opacity = 35), downloads = CardTuning(material = SurfaceMaterial.LIQUID))
        assertEquals(CardTuning(18, 35, SurfaceMaterial.FROSTED), style.card(HomeCard.HISTORY, 8, 100))
        assertEquals(CardTuning(18, 65, SurfaceMaterial.LIQUID), style.card(HomeCard.DOWNLOADS, 8, 100))
        assertEquals(style, Json.decodeFromString<VisualStyle>(Json.encodeToString(style)))
        assertEquals(listOf(DiscoverModule.AI, DiscoverModule.BILIBILI, DiscoverModule.LYRICS, DiscoverModule.YOUTUBE, DiscoverModule.BATCH, DiscoverModule.STATS, DiscoverModule.AI_STATS),
            restoredOrder("AI,unknown,AI", DiscoverModule.entries))
    }

    @Test fun mixedFontsPreserveSupplementaryCharactersAndLatinPositions() {
        val text = "Aria 夜曲，𠀀 09"
        val styled = styledScripts(text, FontFamily.Serif)
        assertEquals(text, styled.text)
        assertEquals(listOf("夜曲，𠀀"), styled.spanStyles.map { text.substring(it.start, it.end) })
    }
}
