package app.semplice.player

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceRecoveryDeviceTest {
    private val completeJson = Json { encodeDefaults = true }
    private class FaultStore : DataStore<Preferences> {
        var failure: Exception? = null
        private var saved = emptyPreferences()
        override val data = flow {
            failure?.let { throw it }
            emit(saved)
        }
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(saved).also { saved = it }
    }

    private val presets = stringPreferencesKey("theme_presets")
    private val visual = stringPreferencesKey("visual_style")
    private val light = stringPreferencesKey("theme_background_light")
    private val legacy = """{"id":"old","name":"Record","style":{"glass":true,"theme":"SYSTEM",
        "dayTheme":"LIGHT","nightTheme":"DARK","accent":"PURPLE","fontPercent":175,
        "visual":{"playerLayout":"VINYL"}}}"""
    private val broken = legacy.replace("\"old\"", "\"broken\"").replace("VINYL", "INVALID_LAYOUT")

    @Test fun cleanupRequiresACompleteReadAndPreservesAssetsUsedOnlyByPresetsOrPageFonts() = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "appearance-qa-" + UUID.randomUUID()).apply { check(mkdir()) }
        val context = object : ContextWrapper(app) {
            override fun getFilesDir(): File = root
        }
        try {
            val store = FaultStore()
            val settings = SettingsRepository(store)
            val images = ThemeImages(context, settings)
            fun create(path: String) = root.resolve(path).apply { parentFile!!.mkdirs(); writeText("asset") }
            val current = create("theme-backgrounds/" + "1".repeat(32) + ".png")
            val archived = create("theme-backgrounds/" + "2".repeat(32) + ".gif")
            val unused = create("theme-backgrounds/" + "3".repeat(32) + ".mp4")
            val font = create("typefaces/" + "4".repeat(64) + ".font")
            val candidates = setOf(current, archived, unused, font)
            val names = candidates.map { it.name }.toSet()
            val appearance = AppSettings(darkBackground = ThemeBackground(archived.name)).snapshot()
            val valid = Json.encodeToString(ThemePreset("archived", "Saved", appearance))
            val style = Json.encodeToString(VisualStyle(typeOverrides = mapOf("PLAYER/TITLE" to TextTuning(chinese = font.name))))
            store.edit {
                it[light] = "${current.name},0,100,80"
                it[visual] = style
                it[presets] = "[$valid]"
            }
            store.failure = IOException("simulated read failure")
            images.cleanInactive(names)
            assertTrue(candidates.all { it.isFile })
            store.failure = CancellationException("cancel cleanup")
            assertTrue(runCatching { images.cleanInactive(names) }.exceptionOrNull() is CancellationException)
            store.failure = null
            store.edit { it[presets] = "[$broken,$valid]" }
            images.cleanInactive(names)
            assertTrue(candidates.all { it.isFile })
            store.edit { it[presets] = "[$valid]"; it[visual] = "{" }
            images.cleanInactive(names)
            assertTrue(candidates.all { it.isFile })
            store.edit { it[visual] = style }
            images.cleanInactive(names)
            assertFalse(unused.exists())
            assertTrue((candidates - unused).all { it.isFile })
        } finally { root.deleteRecursively() }
    }

    @Test fun missingPreviousImageDoesNotBlockCoverOrSilentlyValidateABrokenNewImage() = runBlocking {
        val store = FaultStore()
        val settings = SettingsRepository(store)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val images = ThemeImages(context, settings)
        val page = StylePage.PLAYER
        val pack = ThemePack.LIGHT
        val missing = ThemeBackground(UUID.randomUUID().toString().replace("-", "") + ".png")
        settings.setBackground(pack, missing, page)
        val before = settings.settings.first().snapshot().editPage(page)
        val selected = before.withSource(pack, BackgroundSource.COVER)
        val id = UUID.randomUUID().toString()
        try {
            images.applyDraft(id, page, before, selected)
            val reopened = SettingsRepository(store).settings.first().snapshot()
            assertEquals(selected, reopened.editPage(page))
            assertEquals(BackgroundSource.COVER, reopened.resolvePage(page, pack).source)
            assertNull(reopened.resolvePage(page, pack).wallpaper)
            val custom = selected.withSource(pack, BackgroundSource.CUSTOM)
            val failure = runCatching { images.applyDraft(id, page, selected, custom) }.exceptionOrNull()
            assertTrue(failure is MissingDraftImage)
            assertTrue(images.hasApplied(page, selected))
        } finally { images.discardDraft(id) }
    }

    @Test fun malformedPresetDoesNotHideOrOverwriteItsNeighborsOnTheNextEdit() = runBlocking {
        val store = FaultStore()
        val settings = SettingsRepository(store)
        val modernStyle = AppSettings(visual = VisualStyle(cards = CardTuning(material = SurfaceMaterial.LIQUID)))
        val modern = completeJson.encodeToString(ThemePreset("new", "Current", modernStyle.snapshot()))
        store.edit { it[presets] = "[$legacy,$broken,$modern,$legacy]" }
        val items = settings.settings.first().themePresets
        assertEquals(listOf("old", "new"), items.map { it.id })
        val old = items.first().style
        assertEquals(150, old.fontPercent)
        assertEquals(PlayerLayout.CLASSIC, old.visual.playerLayout)
        assertEquals(CoverPresentation.VINYL, old.visual.coverPresentation)
        assertFalse(old.visual.inlineShortcuts)
        assertEquals(SurfaceMaterial.SOLID, old.visual.cards.material)
        assertTrue(items.last().style.visual.inlineShortcuts)
        assertEquals(SurfaceMaterial.LIQUID, items.last().style.visual.cards.material)
        settings.createPreset("Third")
        settings.editPreset("new", name = "Renamed")
        val after = SettingsRepository(store).settings.first().themePresets
        assertEquals(listOf("Record", "Renamed", "Third"), after.map { it.name })
        assertEquals(items.map { it.style }, after.take(2).map { it.style })
    }
}
