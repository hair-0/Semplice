package app.semplice.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.CornerChoice
import app.semplice.player.data.FontChoice
import app.semplice.player.data.PublishedDownload
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.SystemThemeSlot
import app.semplice.player.data.ThemePack
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.downloads.DownloadTask
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThemeHistoryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun namedThemePresetsPersistFullAppearanceAndKeepSharedWallpapersUntilLastUse() = runBlocking(Dispatchers.IO) {
        val settings = context.sempliceGraph.settings
        val images = context.sempliceGraph.themeImages
        val token = UUID.randomUUID().toString().take(7)
        val restore = "Restore $token"
        val label = "Saved $token"
        val asset = File.createTempFile("qa-wallpaper-", ".png", context.cacheDir)
        images.savePreset(restore)
        val restoreId = settings.settings.first().themePresets.single { it.name == restore }.id
        var presetId: String? = null
        try {
            val bitmap = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff125596.toInt())
            asset.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            settings.bindTheme(SystemThemeSlot.DAY, ThemePack.DARK)
            settings.setFont(FontChoice.SERIF)
            settings.setFontPercent(115)
            settings.setCorners(CornerChoice.LARGE)
            images.replace(ThemePack.DARK, Uri.fromFile(asset))
            val bg = requireNotNull(settings.settings.first().darkBackground)
            assertEquals(100, bg.visibility)
            assertEquals(0, bg.blur)
            assertEquals(0xff125596.toInt(), requireNotNull(images.load(bg)).bitmap.getPixel(3, 3))
            settings.tuneBackground(ThemePack.DARK, bg.file, blur = 22, visibility = 70, surfaceOpacity = 55)
            val expected = settings.settings.first().snapshot()
            images.savePreset(label)
            val preset = settings.settings.first().themePresets.single { it.name == label }
            presetId = preset.id
            images.remove(ThemePack.DARK)
            settings.setFont(FontChoice.SANS)
            assertNull(settings.settings.first().darkBackground)
            assertNotNull(images.load(bg))
            images.applyPreset(preset.id)
            assertEquals(expected, settings.settings.first().snapshot())
            images.renamePreset(preset.id, "Renamed $token")
            settings.setFontPercent(125)
            images.updatePreset(preset.id)
            val renamed = settings.settings.first().themePresets.single { it.id == preset.id }
            assertEquals("Renamed $token", renamed.name)
            assertEquals(125, renamed.style.fontPercent)
            images.applyPreset(restoreId)
            images.deletePreset(preset.id)
            presetId = null
            assertNull(images.load(bg))
        } finally {
            images.applyPreset(restoreId)
            presetId?.let { images.deletePreset(it) }
            images.deletePreset(restoreId)
            asset.delete()
        }
    }

    @Test fun importedTypefaceLivesAsLongAsItsSavedPreset() = runBlocking(Dispatchers.IO) {
        val settings = context.sempliceGraph.settings
        val images = context.sempliceGraph.themeImages
        val token = UUID.randomUUID().toString()
        val label = "Font " + token
        val asset = File.createTempFile("qa-font-", ".ttf", context.cacheDir)
        context.resources.openRawResource(R.font.crimsontext).use { input -> asset.outputStream().use { input.copyTo(it) } }
        images.savePreset(token)
        val restore = settings.settings.first().themePresets.single { it.name == token }.id
        try {
            images.importFont(app.semplice.player.data.FontSlot.NUMBERS, Uri.fromFile(asset))
            val key = settings.settings.first().visual.numbers
            val font = requireNotNull(app.semplice.player.data.fontFile(context, key))
            assertTrue(font.isFile)
            images.savePreset(label)
            val id = settings.settings.first().themePresets.single { it.name == label }.id
            images.applyPreset(restore)
            assertTrue(font.isFile)
            images.applyPreset(id)
            assertEquals(key, settings.settings.first().visual.numbers)
            images.applyPreset(restore)
            images.deletePreset(id)
            assertTrue(!font.exists())
        } finally {
            images.applyPreset(restore)
            settings.settings.first().themePresets.firstOrNull { it.name == label }?.let { images.deletePreset(it.id) }
            images.deletePreset(restore)
            asset.delete()
        }
        Unit
    }

    @Test fun clearingDownloadHistoryIsCrossSourceAndNeverDeletesActiveTransfersOrPublication() = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val dao = db.downloads()
            for (stage in DownloadStage.entries) {
                dao.save(DownloadTask(if (stage == DownloadStage.COMPLETE) "old-source" else "plugin:bilibili",
                    stage.name, stage.name, "", "https://example.invalid/audio", "audio/mp4", stage.name,
                    stage = stage.name, updatedAt = 1))
            }
            db.organizing().savePublished(PublishedDownload("old-source", "COMPLETE", "owned-audio"))
            assertEquals(3, dao.historyCount().first())
            dao.clearHistory()
            assertEquals(0, dao.historyCount().first())
            assertEquals(setOf(DownloadStage.QUEUED, DownloadStage.DOWNLOADING, DownloadStage.FINISHING),
                dao.unfinished().map { it.state }.toSet())
            assertEquals("owned-audio", db.organizing().publishedTrack("old-source", "COMPLETE"))
        } finally {
            db.close()
        }
    }
}
