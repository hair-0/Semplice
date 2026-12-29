package app.semplice.player.script

import android.graphics.Bitmap
import app.semplice.player.PlaybackDeviceFixture
import app.semplice.player.library.CoverCache
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ArtworkImportDeviceTest : PlaybackDeviceFixture() {
    @Test fun confirmedArtworkSurvivesOfflineApprovalAndCacheRecreation(): Unit = runBlocking(Dispatchers.IO) {
        val id = trackId(fixture("qa.wav", "audio/wav"))
        val cache = CatalogArtwork()
        val url = "https://coverartarchive.org/release/demo/front-500".toHttpUrl()
        val color = 0xff2287b4.toInt()
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val png = ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        bitmap.recycle()
        val store = CoverCache(context)
        val digest = "qa"
        try {
            val preview = cache.load(digest, url, { true }, { decodeIcon(it) != null }) {
                if (it == url) throw IOException("image_http_404")
                png
            }
            assertArrayEquals(png, preview)
            val confirmed = cache.load(digest, url, { true }, { decodeIcon(it) != null }) { error("offline") }
            store.setOverride(id, confirmed)
            assertTrue(store.version(id) > 0)
            val fresh = CoverCache(context)
            assertEquals(color, requireNotNull(fresh.loadOverride(id, 128)).getPixel(31, 31))
            assertTrue(runCatching { store.setOverride(id, "<html>".encodeToByteArray()) }.isFailure)
            assertEquals(color, requireNotNull(CoverCache(context).loadOverride(id, 128)).getPixel(31, 31))
        } finally { store.clearOverride(id) }
    }
}
