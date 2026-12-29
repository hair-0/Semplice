package app.semplice.player

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.data.BackupOptions
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackSelection
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistArchiveDeviceTest : PlaybackDeviceFixture() {
    @Test fun restoresPlaylistCoverStarAndCustomOrderAndExchangesM3uWithoutExposingUris(): Unit =
        runBlocking(Dispatchers.IO) {
            val first = trackId(fixture("qa.wav", "audio/wav"))
            val second = trackId(fixture("qa.flac", "audio/flac"))
            val archive = graph.archive.library
            val library = graph.library
            val name = "transfer-" + UUID.randomUUID()
            val zip = File(context.cacheDir, "$name.zip")
            val m3u = File(context.cacheDir, "$name.m3u8")
            val source = library.createPlaylist(name)
            val ordered = listOf(second, first)
            try {
                library.addToPlaylist(source, first)
                library.addToPlaylist(source, second)
                library.setPlaylistStar(source, true)
                library.reorder("track:PLAYLIST:$source", ordered)
                val image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
                val output = ByteArrayOutputStream()
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output))
                graph.covers.setOverride("playlist-cover:$source", output.toByteArray())
                archive.export(Uri.fromFile(zip), BackupOptions(config = false, metadata = false, lyrics = false, art = true))
                library.deletePlaylist(source)
                graph.covers.clearOverride("playlist-cover:$source")

                repeat(2) {
                    val preview = archive.inspect(Uri.fromFile(zip), listsFromZipOnly = true)
                    try {
                        archive.restore(preview, emptyMap(), false)
                    } finally { preview.discard() }
                }
                val restored = library.playlists.first().single { it.name == name }
                assertNotEquals(source, restored.id)
                assertTrue(restored.starred)
                assertTrue(graph.covers.hasOverride("playlist-cover:${restored.id}"))
                val selection = TrackSelection(TrackFilter.PLAYLIST, restored.id.toString())
                assertEquals(ordered, library.selectionIds(selection))

                archive.exportPlaylist(Uri.fromFile(m3u), restored.id)
                assertFalse("content://" in m3u.readText())
                val preview = archive.inspect(Uri.fromFile(m3u), "$name M3U")
                try {
                    assertEquals(ordered, preview.matches.map { it.candidates.single().id })
                    archive.restore(preview, emptyMap(), false)
                } finally { preview.discard() }
                val imported = library.playlists.first().single { it.name == "$name M3U" }
                assertEquals(ordered, graph.db.aiRecords().playlistSongs(imported.id))
            } finally {
                zip.delete()
                m3u.delete()
                library.playlists.first().filter { it.name.startsWith(name) }.forEach {
                    library.deletePlaylist(it.id)
                    graph.covers.clearOverride("playlist-cover:${it.id}")
                }
            }
        }
}
