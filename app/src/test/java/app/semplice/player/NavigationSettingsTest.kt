package app.semplice.player

import app.semplice.player.data.ThemeMode
import app.semplice.player.design.pillDestination
import app.semplice.player.design.pillPreview
import app.semplice.player.plugins.PluginSearchProvider
import app.semplice.player.plugins.PluginSearchRegistry
import app.semplice.player.plugins.PluginSearchResult
import app.semplice.player.plugins.PluginTrackId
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
            override suspend fun search(keyword: String) =
                listOf(PluginSearchResult(PluginTrackId(providerId, "source-1", "track-3"), keyword))
        }
        val registry = PluginSearchRegistry(listOf(testProvider))
        assertSame(testProvider, registry.providerFor("fake"))
        assertEquals(PluginTrackId("fake", "source-1", "track-3"), testProvider.search("Piano").single().id)
        assertThrows(IllegalArgumentException::class.java) { PluginSearchRegistry(listOf(testProvider, testProvider)) }
    }
}
