package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DraftCommitDeviceTest {
    private val page = StylePage.PLAYER
    private val light = ThemePack.LIGHT
    private val dark = ThemePack.DARK

    // Isolate the real DataStore, permanent theme files, staged files and decoded image cache.
    private class Sandbox(app: Context, val root: File) {
        private val context = object : ContextWrapper(app) {
            override fun getCacheDir(): File = root.resolve("cache").apply { mkdirs() }
            override fun getFilesDir(): File = root.resolve("files").apply { mkdirs() }
        }
        private var owner = SupervisorJob()
        private fun openSettings() = SettingsRepository(PreferenceDataStoreFactory.create(
            migrations = listOf(ZetaDefaults, LibraryCategoriesMigration),
            scope = CoroutineScope(owner + Dispatchers.IO),
            produceFile = { root.resolve("theme.preferences_pb") },
        ))
        var settings = openSettings()
        var images = ThemeImages(context, settings)
        suspend fun appearance() = settings.settings.first().snapshot()
        suspend fun close() = owner.cancelAndJoin()
        suspend fun reopen() {
            close()
            owner = SupervisorJob()
            settings = openSettings()
            images = ThemeImages(context, settings)
        }

        fun directory(id: String) = context.cacheDir.resolve("page-drafts/$id")
        fun saved(image: ThemeBackground) = context.filesDir.resolve("theme-backgrounds/" + image.file)
        fun png(color: Int): Uri {
            val file = root.resolve("source-$color.png")
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(color)
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            return Uri.fromFile(file)
        }
    }

    private fun isolated(test: suspend Sandbox.() -> Unit) = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "draft-qa-" + UUID.randomUUID()).apply { check(mkdir()) }
        val sandbox = Sandbox(app, root)
        try { sandbox.test() } finally {
            sandbox.close()
            root.deleteRecursively()
        }
    }

    @Test fun replacingAndCancellingNeverExposeStagedFilesToAnotherDraftOrTheLibrary() = isolated {
        val id = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val original = appearance()
        val previous = ThemeBackground("flow-dusk", blur = 12, visibility = 50, surfaceOpacity = 64)
        val first = images.stage(id, png(0xff225588.toInt()), previous)
        assertEquals(0, first.blur)
        assertEquals(100, first.visibility)
        assertEquals(64, first.surfaceOpacity)
        assertNotNull(images.load(first, draftId = id))
        assertNull(images.load(first, draftId = other))
        assertNull(images.load(first))
        val second = images.stage(id, png(0xffaabbcc.toInt()), first)
        val edit = original.editPage(page).withImage(light, second).withImage(dark, first)
        images.pruneDraft(id, edit)
        assertEquals(setOf(first.file, second.file), directory(id).list().orEmpty().toSet())
        images.pruneDraft(id, edit.withImage(dark, null))
        assertEquals(setOf(second.file), directory(id).list().orEmpty().toSet())
        assertNull(images.load(first, draftId = id))
        assertNotNull(images.load(second, draftId = id))
        val invalid = root.resolve("unreadable.png").apply { writeText("broken") }
        assertTrue(runCatching { images.stage(id, Uri.fromFile(invalid), second) }.isFailure)
        assertEquals(setOf(second.file), directory(id).list().orEmpty().toSet())
        images.discardDraft(id)
        assertFalse(directory(id).exists())
        assertNull(images.load(second, draftId = id))
        assertFalse(saved(first).exists() || saved(second).exists())
        assertEquals(original, appearance())
    }

    @Test fun commitMergesOnlyThisPageAndRetainsImagesUntilTheLastPresetIsDeleted() = isolated {
        val id = UUID.randomUUID().toString()
        val before = appearance().editPage(page)
        val color = 0xff2c5797.toInt()
        val staged = images.stage(id, png(color), before.light)
        val edit = before.withImage(light, staged).withSource(dark, BackgroundSource.SOLID, 0x124365)
            .copy(fonts = mapOf("PLAYER/BODY" to TextTuning(weight = 700)))
        val global = appearance().editPage(StylePage.GLOBAL)
        val changed = ThemeBackground("flow-dusk", visibility = 63)
        settings.commitPage(StylePage.GLOBAL, global, global.withImage(light, changed))
        settings.editVisual { it.copy(panelOpacity = 83, panelFrost = 41) }
        images.applyDraft(id, page, before, Json.decodeFromString<PageEdit>(Json.encodeToString(edit)))
        assertFalse(directory(id).exists())
        assertTrue(saved(staged).isFile)
        images.savePreset("Before switching")
        reopen()
        val persisted = appearance()
        assertEquals(edit, persisted.editPage(page))
        assertEquals(changed, persisted.lightBackground)
        assertEquals(83, persisted.visual.panelOpacity)
        assertEquals(41, persisted.visual.panelFrost)
        assertEquals(0xff124365.toInt(), persisted.resolvePage(page, dark).solid)
        assertEquals(color, requireNotNull(images.load(staged)).bitmap.getPixel(3, 3))
        val preset = settings.settings.first().themePresets.single()
        assertEquals(persisted, preset.style)
        val hide = edit.withSource(light, BackgroundSource.COVER)
        images.applyDraft(UUID.randomUUID().toString(), page, edit, hide)
        assertEquals(BackgroundSource.COVER, appearance().resolvePage(page, light).source)
        assertTrue(staged.file in appearance().files)
        images.replace(light, png(0xff774522.toInt()), page)
        val latest = requireNotNull(appearance().resolvePage(page, light).wallpaper)
        assertNotEquals(staged.file, latest.file)
        assertTrue(saved(staged).isFile && saved(latest).isFile)
        assertEquals(setOf(staged.file, latest.file), settings.assetsFor(settings.exportValues()))
        images.deletePreset(preset.id)
        assertFalse(saved(staged).exists())
        assertNull(images.load(staged))
        assertTrue(saved(latest).isFile)
    }

    @Test fun simultaneousEditsHaveExactlyOneWinnerAndNoOrphanedPermanentFiles() = isolated {
        val before = appearance().editPage(page)
        val drafts = listOf(0xff1177bb.toInt(), 0xffcc6622.toInt()).associate { color ->
            val id = UUID.randomUUID().toString()
            id to images.stage(id, png(color), null)
        }
        val attempts = coroutineScope {
            drafts.map { (id, image) ->
                async {
                    image to runCatching { images.applyDraft(id, page, before, before.withImage(light, image)) }
                }
            }.awaitAll()
        }
        val winner = attempts.single { it.second.isSuccess }.first
        val loser = attempts.single { it.second.isFailure }
        assertTrue(loser.second.exceptionOrNull() is IllegalStateException)
        drafts.keys.forEach { images.discardDraft(it) }
        reopen()
        assertEquals(before.withImage(light, winner), appearance().editPage(page))
        assertTrue(saved(winner).isFile)
        assertFalse(saved(loser.first).exists())
        assertEquals(setOf(winner.file), settings.assetsFor(settings.exportValues()))
    }

    @Test fun restoringOlderAndNewerPresetsPreservesTheCollectionAndMigratesOnlyOnce() = isolated {
        val old = VisualStyle(playerLayout = PlayerLayout.IMMERSIVE,
            wallpapers = mapOf("PLAYER/DARK" to ThemeBackground("flow-ocean")))
        val future = VisualStyle(panelFrost = 22,
            playerBackgrounds = mapOf("LIGHT" to PlayerBackground(BackgroundSource.SOLID)))
        val presets = listOf(
            ThemePreset("old", "Original", AppSettings(visual = old).snapshot()),
            ThemePreset("future", "Newer", AppSettings(visual = future).snapshot()),
        )
        val raw = Json.encodeToString(presets).replace("\"source\":\"SOLID\"", "\"source\":\"FUTURE_SOURCE\"")
        assertTrue("FUTURE_SOURCE" in raw)
        val backup = mapOf(
            "visual_style" to Json.encodeToString(old),
            "theme_presets" to raw,
        )
        assertTrue(settings.assetsFor(backup).isEmpty())
        settings.restoreValues(backup, profiles = "{}", locale = null)
        settings.finishRestore()
        val restored = settings.settings.first()
        assertEquals(listOf("old", "future"), restored.themePresets.map { it.id })
        val expected = restored.snapshot().editPage(page)
        assertEquals(BackgroundSource.COVER, expected.player[light.name]?.source)
        assertEquals(BackgroundSource.CUSTOM, expected.player[dark.name]?.source)
        assertEquals(expected, restored.themePresets.first().style.editPage(page))
        settings.editVisual { it.copy(playerLayout = PlayerLayout.MINIMAL, globalWallpaper = true) }
        reopen()
        assertEquals(expected, appearance().editPage(page))
        images.applyPreset("future")
        assertEquals(BackgroundSource.GLOBAL, appearance().resolvePage(page, light).source)
        assertEquals(22, appearance().visual.panelFrost)
    }

    @Test fun failedSecondImageRollsBackTheFirstWithoutChangingEitherTheme() = isolated {
        val original = appearance()
        val before = original.editPage(page)
        for (missing in listOf(true, false)) {
            val id = UUID.randomUUID().toString()
            val day = images.stage(id, png(0xff9467ab.toInt()), null)
            val night = images.stage(id, png(0xff235778.toInt()), null)
            val file = directory(id).resolve(night.file)
            if (missing) assertTrue(file.delete()) else file.writeText("changed after preview")
            val edit = before.withImage(light, day).withImage(dark, night)
            val error = runCatching { images.applyDraft(id, page, before, edit) }.exceptionOrNull()
            assertEquals(night.file, (error as? MissingDraftImage)?.filename)
            assertEquals(original, appearance())
            assertFalse(saved(day).exists() || saved(night).exists())
            assertEquals(night, images.stage(id, png(0xff235778.toInt()), null))
            assertEquals(night.file.substringBefore('.'), file.backgroundId())
            images.discardDraft(id)
        }
    }
}
