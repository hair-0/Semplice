package app.semplice.player

import androidx.datastore.preferences.core.*
import app.semplice.player.data.*
import app.semplice.player.design.extensionEnabled
import app.semplice.player.design.installedExtensions
import app.semplice.player.library.LibraryCategory
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ZetaSettingsTest {
    @Test fun hiddenDefaultChoosesFirstVisibleAndPreservesPlaylistStyle() = runTest {
        val order = stringPreferencesKey("library_category_order")
        val hidden = stringPreferencesKey("library_hidden_categories")
        val selected = stringPreferencesKey("library_default")
        val visual = stringPreferencesKey("visual_style")
        val previous = mutablePreferencesOf(
            order to "PLAYLISTS,FOLDERS,ARTISTS,ALBUMS,FAVORITES,DOWNLOADS",
            hidden to "FOLDERS,PLAYLISTS,DOWNLOADS",
            selected to "PLAYLISTS",
            visual to """{"gridLibrary":["PLAYLISTS","ARTISTS"],"libraryDensities":{"PLAYLISTS:songs":2,"ARTISTS":4}}""",
        )
        assertTrue(LibraryCategoriesMigration.shouldMigrate(previous))
        val after = LibraryCategoriesMigration.migrate(previous)
        assertEquals("PLAYLISTS,FOLDERS,ARTISTS,ALBUMS,FAVORITES,DOWNLOADS", after[order])
        assertEquals("PLAYLISTS,FOLDERS,DOWNLOADS", after[hidden])
        assertEquals("ARTISTS", after[selected])
        val style = Json.decodeFromString<VisualStyle>(requireNotNull(after[visual]))
        assertEquals(setOf("PLAYLISTS", "ARTISTS"), style.gridLibrary)
        assertEquals(mapOf("PLAYLISTS:songs" to 2, "ARTISTS" to 4), style.libraryDensities)
        assertFalse(LibraryCategoriesMigration.shouldMigrate(after))
        assertEquals(after, LibraryCategoriesMigration.migrate(after))
        previous[hidden] = "FOLDERS,ALBUMS,FAVORITES,ARTISTS,DOWNLOADS"
        val onlyPlaylists = LibraryCategoriesMigration.migrate(previous)
        assertEquals("PLAYLISTS", onlyPlaylists[selected])
        assertEquals(previous[visual], onlyPlaylists[visual])
        previous[hidden] = previous[hidden] + ",PLAYLISTS"
        val allHidden = LibraryCategoriesMigration.migrate(previous)
        assertEquals("ALBUMS", allHidden[selected])
        assertFalse("ALBUMS" in allHidden[hidden].orEmpty())
    }

    @Test fun alphaAddsJustThePlaylistCategoryWithoutMovingExistingTabs() = runTest {
        val order = stringPreferencesKey("library_category_order")
        val selected = stringPreferencesKey("library_default")
        val previous = mutablePreferencesOf(order to "FOLDERS,ARTISTS,FAVORITES,DOWNLOADS,ALBUMS", selected to "FOLDERS")
        val current = LibraryCategoriesMigration.migrate(previous)
        assertEquals("FOLDERS,ARTISTS,FAVORITES,DOWNLOADS,ALBUMS,PLAYLISTS", current[order])
        assertEquals("FOLDERS", current[selected])
        assertFalse(LibraryCategoriesMigration.shouldMigrate(current))
    }

    @Test fun freshSettingsAddNewEntriesAfterTheOriginalExploreOrder() = runTest {
        val fresh = ZetaDefaults.migrate(emptyPreferences())
        val expectedOrder = restoredOrder("BILIBILI,YOUTUBE,LYRICS,AI,BATCH,STATS", DiscoverModule.entries)
        val settings = AppSettings()
        assertEquals(expectedOrder, settings.discoverOrder)
        assertEquals(expectedOrder, restoredOrder(fresh[stringPreferencesKey("discover_modules")], DiscoverModule.entries))
        assertEquals(listOf(LibraryCategory.ALBUMS, LibraryCategory.FAVORITES,
            LibraryCategory.ARTISTS, LibraryCategory.FOLDERS, LibraryCategory.PLAYLISTS), settings.visibleLibraryCategories)
        val visual = Json.decodeFromString<VisualStyle>(requireNotNull(fresh[stringPreferencesKey("visual_style")]))
        assertEquals(68, visual.miniHeight)
        assertEquals(40, visual.miniControls)
        assertEquals(90, visual.lyricsScale)
        assertEquals(2, visual.seekStyle)
        assertEquals(setOf("SMOOTH", "FADE", "SCALE", "WAVE", "KARAOKE"), visual.lyricEffects)
        assertEquals("flow-ocean", decodeBackground(fresh[stringPreferencesKey("theme_background_dark")])?.file)
        assertEquals("ASK", settings.infoNetwork)
        assertTrue(settings.disabledModules.isEmpty() && settings.hiddenModules.isEmpty())
        for (key in listOf("info_network", "bilibili_enabled", "youtube_enabled", "direct_lyrics",
            "ai_workflow_preferences", "theme_presets", "write_file_tags")) {
            assertFalse(key, fresh.asMap().keys.any { it.name == key })
        }
    }

    @Test fun sparsePreZetaPreferencesKeepAnIntentionalBlankBackgroundAndCustomOrder() = runTest {
        val previous = mutablePreferencesOf(
            stringPreferencesKey("discover_modules") to "STATS,AI,BILIBILI",
            stringPreferencesKey("discover_hidden") to "STATS,LYRICS",
            stringPreferencesKey("library_category_order") to "FOLDERS,ALBUMS",
            stringPreferencesKey("library_default") to "FOLDERS",
            booleanPreferencesKey("bilibili_enabled") to true,
            booleanPreferencesKey("direct_lyrics") to false,
        )
        val upgraded = ZetaDefaults.migrate(previous)
        assertFalse(ZetaDefaults.shouldMigrate(upgraded))
        assertEquals(previous.asMap().size + 1, upgraded.asMap().size)
        for ((key, value) in previous.asMap()) assertEquals(value, upgraded.asMap()[key])
        assertNull(upgraded[stringPreferencesKey("theme_background_light")])
        assertNull(upgraded[stringPreferencesKey("theme_background_dark")])
        assertNull(upgraded[stringPreferencesKey("visual_style")])
        assertNull(upgraded[intPreferencesKey("app_font_percent")])
        assertNull(upgraded[stringPreferencesKey("disabled_extensions")])
        assertEquals(upgraded.asMap(), ZetaDefaults.migrate(upgraded).asMap())
    }

    @Test fun resettingLayoutRevealsHiddenShortcutsWithoutReactivatingDisabledPlugins() = runTest {
        val disabled = stringPreferencesKey("disabled_extensions")
        val hidden = stringPreferencesKey("discover_hidden")
        val network = stringPreferencesKey("info_network")
        val lyrics = booleanPreferencesKey("direct_lyrics")
        val before = mutablePreferencesOf(disabled to "BATCH,AI_STATS", hidden to "STATS,BATCH",
            network to "DENY", lyrics to false)
        val migrated = ZetaDefaults.migrate(before).toMutablePreferences()
        ZetaDefaults.applyAppearance(migrated)
        assertNull(migrated[hidden])
        assertEquals(before[disabled], migrated[disabled])
        assertEquals("DENY", migrated[network])
        assertEquals(false, migrated[lyrics])
        assertFalse(ZetaDefaults.shouldMigrate(migrated))
    }

    @Test fun visibilityNeverGrantsOrRevokesPluginAccess() {
        val hidden = AppSettings(hiddenModules = DiscoverModule.entries.toSet(),
            bilibiliEnabled = true, youtubeEnabled = false, lyricsEnabled = true, infoEnabled = false,
            disabledModules = setOf(DiscoverModule.STATS, DiscoverModule.BATCH))
        val visible = hidden.copy(hiddenModules = emptySet(), discoverOrder = hidden.discoverOrder.reversed())
        val enabled = setOf(DiscoverModule.BILIBILI, DiscoverModule.LYRICS, DiscoverModule.AI_STATS)
        for (settings in listOf(hidden, visible)) {
            assertEquals(enabled, DiscoverModule.entries.filter { settings.extensionEnabled(it, false) }.toSet())
            assertEquals(enabled + DiscoverModule.AI,
                DiscoverModule.entries.filter { settings.extensionEnabled(it, true) }.toSet())
        }
        assertEquals(DiscoverModule.entries.toSet(), visible.discoverOrder.toSet())
    }

    @Test fun registryContainsOnlyModulesBundledWithThisEdition() {
        assertTrue(installedExtensions.isEmpty())
    }
}
