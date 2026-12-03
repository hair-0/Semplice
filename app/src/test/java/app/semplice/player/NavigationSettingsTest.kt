package app.semplice.player

import app.semplice.player.data.ThemeMode
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemePack
import app.semplice.player.data.libraryOrder
import app.semplice.player.design.pillDestination
import app.semplice.player.design.pillPreview
import app.semplice.player.plugins.PluginSearchProvider
import app.semplice.player.plugins.PluginSearchRegistry
import app.semplice.player.plugins.PluginSearchResult
import app.semplice.player.plugins.PluginSearchPage
import app.semplice.player.plugins.PluginTrackId
import app.semplice.player.library.LibraryCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationSettingsTest {
    @Test fun dragProjectsToNearestTabAndClampsBothEnds() {
        fun from(origin: Int, moved: Float) = pillDestination(pillPreview(origin, moved, 80f, 4), 4)
        assertEquals(0, from(0, 39f))
        assertEquals(1, from(0, 41f))
        assertEquals(2, from(0, 144f))
        assertEquals(1, from(3, -144f))
        assertEquals(3, from(2, 800f))
        assertEquals(0, from(2, -800f))
    }

    @Test fun forcedThemesAreIndependentOfSystemTheme() {
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
        assertTrue(ThemeMode.DARK.isDark(systemDark = false))
        assertFalse(ThemeMode.SYSTEM.isDark(systemDark = false))
        assertTrue(ThemeMode.SYSTEM.isDark(systemDark = true))
    }

    @Test fun pluginRegistryStartsEmptyAndCanResolveAStableProvider() = runTest {
        assertTrue(PluginSearchRegistry().providerIds.isEmpty())
        assertNull(PluginSearchRegistry().providerFor("fake"))
        val testProvider = object : PluginSearchProvider {
            override val providerId = "fake"
            override suspend fun search(keyword: String, page: Int) =
                PluginSearchPage(listOf(PluginSearchResult("source-1", keyword)), null)
            override suspend fun tracks(sourceId: String) = emptyList<app.semplice.player.plugins.PluginTrack>()
            override suspend fun resolveAudio(id: PluginTrackId) = error("not used by this test")
        }
        val registry = PluginSearchRegistry(listOf(testProvider))
        assertSame(testProvider, registry.providerFor("fake"))
        assertEquals("source-1", testProvider.search("Piano", 1).results.single().sourceId)
        assertThrows(IllegalArgumentException::class.java) { PluginSearchRegistry(listOf(testProvider, testProvider)) }
    }

    @Test fun dayAndNightBindingsSelectIndependentlyOfTheAccentAndIcon() {
        val theme = AppSettings(dayTheme = ThemePack.DARK, nightTheme = ThemePack.LIGHT)
        assertEquals(ThemePack.DARK, theme.effectiveTheme(false))
        assertEquals(ThemePack.LIGHT, theme.effectiveTheme(true))
        assertEquals(ThemePack.DARK, theme.copy(theme = ThemeMode.DARK).effectiveTheme(true))
    }

    @Test fun categoryOrderKeepsSavedValidIdsAndAppendsNewOnes() {
        val order = libraryOrder("FAVORITES,invalid,ALBUMS,FAVORITES")
        assertEquals(listOf(LibraryCategory.FAVORITES, LibraryCategory.ALBUMS), order.take(2))
        assertEquals(LibraryCategory.entries.toSet(), order.toSet())
        assertEquals(LibraryCategory.entries.size, order.size)
    }
}
