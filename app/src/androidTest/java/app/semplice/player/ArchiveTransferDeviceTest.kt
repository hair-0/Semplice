package app.semplice.player

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.library.Favorite
import app.semplice.player.library.Track
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveTransferDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val graph get() = app.sempliceGraph

    @Test fun legacyImportRestoresOrdinaryPlaylistsAndKeepsTrackFavorites(): Unit = runBlocking(Dispatchers.IO) {
        val id = "legacy-" + UUID.randomUUID()
        val file = File(app.cacheDir, "$id.zip")
        val library = graph.db.library()
        val archive = graph.archive.library
        val track = Track(id, "content://test/$id", title = "Moved $id", artist = "Manual")
        val name = "List $id"
        try {
            library.upsertTracks(listOf(track))
            // Legacy records are deliberately unrelated to the local title. The user
            // must choose a match again if the reviewed track changed in the meantime.
            ZipOutputStream(file.outputStream()).use { out ->
                fun record(name: String, json: String) {
                    out.putNextEntry(ZipEntry(name))
                    out.write(json.toByteArray())
                    out.closeEntry()
                }
                record("library.json", """{"version":2,"options":{"config":false,"playlists":true,
                    "metadata":false,"lyrics":false,"art":false,"collections":true},
                    "lists":[{"id":7,"name":"$name","members":["old"],"starred":true}],"favorites":["old"],
                    "online":[],"ranks":[],"modes":[{"scope":"track:PLAYLIST:7","order":"CUSTOM"}],
                    "profiles":null,"artists":[],"history":[],"study":{},"rules":[{"id":"r"}],"queues":[{"id":"q"}]}""")
                record("songs.jsonl", """{"id":"old","tags":{"title":"Other $id","artist":"QA","album":""},"duration":0,"fingerprint":null}""" + "\n")
                record("queue-0.jsonl", "{}\n")
            }
            val preview = archive.inspect(Uri.fromFile(file))
            try {
                assertTrue(preview.options.legacyCollections)
                assertEquals(name, preview.lists.single().name)
                assertTrue(preview.matches.single().candidates.isEmpty())
                val found = archive.findLocal(id).single()
                assertTrue(runCatching { archive.restore(preview, mapOf("old" to id), false) }.isFailure)
                val changed = track.copy(title = "Changed $id")
                library.upsertTracks(listOf(changed))
                assertTrue(runCatching {
                    archive.restore(preview, mapOf("old" to id), false, mapOf("old" to found))
                }.isFailure)
                assertFalse(library.isFavorite(id))
                // A same-name playlist with different contents must survive a restore.
                val existing = graph.library.createPlaylist(name)
                val listsOnly = archive.inspect(Uri.fromFile(file), listsFromZipOnly = true)
                try {
                    assertTrue(listsOnly.listsFromZipOnly)
                    repeat(2) {
                        archive.restore(listsOnly, mapOf("old" to id), false, mapOf("old" to changed))
                    }
                    assertFalse(library.isFavorite(id))
                } finally { listsOnly.discard() }
                val restored = library.playlists().first().single { it.name == "$name (2)" }
                assertTrue(restored.starred)
                assertTrue(graph.db.aiRecords().playlistSongs(existing).isEmpty())
                assertEquals(listOf(id), graph.db.aiRecords().playlistSongs(restored.id))
                assertTrue(graph.db.aiRecords().modes().any { it.scope == "track:PLAYLIST:${restored.id}" })
                archive.restore(preview, mapOf("old" to id), false, mapOf("old" to changed))
                assertTrue(library.isFavorite(id))
                assertEquals(2, library.playlists().first().count { it.name.startsWith(name) })
            } finally { preview.discard() }
            archive.export(Uri.fromFile(file), BackupOptions(config = false, lyrics = false, metadata = false, art = false))
            ZipFile(file).use { zip ->
                assertFalse(zip.entries().asSequence().any { it.name.startsWith("queue-") || it.name.startsWith("playlist-") })
                val index = JSONObject(zip.getInputStream(zip.getEntry("library.json")).bufferedReader().use { it.readText() })
                val records = index.getJSONArray("lists")
                val current = (0 until records.length()).map { records.getJSONObject(it) }.single { it.getString("name") == "$name (2)" }
                assertTrue(current.getBoolean("starred"))
                assertEquals(id, current.getJSONArray("members").getString(0))
                assertFalse(index.has("rules") || index.has("queues"))
            }
        } finally {
            library.playlists().first().filter { it.name.startsWith(name) }.forEach { graph.library.deletePlaylist(it.id) }
            library.deleteFavorite(Favorite(id))
            library.deleteTrack(id)
            file.delete()
        }
    }

    @Test fun emptyCandidatesCanBeManuallyMatchedButStaleChoicesCannotWrite(): Unit = runBlocking(Dispatchers.IO) {
        val name = "manual-" + UUID.randomUUID()
        val file = File(app.cacheDir, "$name.m3u8")
        val library = graph.db.library()
        val archive = graph.archive.library
        val track = Track(name, Uri.fromFile(file).toString(), title = name, artist = "Manual")
        try {
            file.writeText("#EXTM3U\n#EXTINF:200,Unknown - Other\n./missing.mp3\n")
            library.upsertTracks(listOf(track))
            val preview = archive.inspect(Uri.fromFile(file), name)
            try {
                val row = preview.matches.single()
                assertTrue(row.candidates.isEmpty())
                val found = archive.findLocal(name).single()
                val key = row.original.id
                assertTrue(runCatching { archive.restore(preview, mapOf(key to name), false) }.isFailure)
                val changed = track.copy(title = name + " changed")
                library.upsertTracks(listOf(changed))
                assertTrue(runCatching {
                    archive.restore(preview, mapOf(key to name), false, mapOf(key to found))
                }.isFailure)
                assertFalse(library.playlists().first().any { it.name == name })
                archive.restore(preview, mapOf(key to name), false, mapOf(key to changed))
                val list = library.playlists().first().single { it.name == name }
                assertEquals(listOf(name), graph.db.aiRecords().playlistSongs(list.id))
            } finally { preview.discard() }
        } finally {
            library.playlists().first().filter { it.name == name }.forEach { library.deletePlaylist(it.id) }
            library.deleteTrack(name)
            file.delete()
        }
    }

    @Test fun unavailablePlaylistMembersRetainOnlyVerifiedLinksAndEmptyListsKeepTheirStars(): Unit =
        runBlocking(Dispatchers.IO) {
            val name = "offline-" + UUID.randomUUID()
            val file = File(app.cacheDir, "$name.zip")
            val db = graph.db.library()
            val archive = graph.archive.library
            val track = Track(name, "content://test/$name", title = name, artist = "QA", durationMs = 10_000)
            try {
                db.upsertTracks(listOf(track))
                val source = graph.library.createPlaylist(name)
                graph.library.addToPlaylist(source, track.id)
                graph.library.setPlaylistStar(source, true)
                db.upsertTracks(listOf(track.copy(available = false)))
                archive.export(Uri.fromFile(file), BackupOptions(config = false, metadata = false, lyrics = false, art = false))
                graph.library.deletePlaylist(source)

                suspend fun restored(expectedOffline: Int): Long {
                    val preview = archive.inspect(Uri.fromFile(file), listsFromZipOnly = true)
                    try {
                        assertEquals(expectedOffline, preview.offlineCount)
                        assertEquals(name, preview.matches.single { it.original.id == name }.original.tags.title)
                        repeat(2) { archive.restore(preview, emptyMap(), false) }
                        val result = graph.library.playlists.first().single { it.name.startsWith(name) }
                        assertTrue(result.starred)
                        return result.id
                    } finally { preview.discard() }
                }

                val linked = restored(1)
                assertEquals(listOf(name), graph.db.aiRecords().playlistSongs(linked))
                assertTrue(db.playlistTracksForQueue(linked).isEmpty())
                db.upsertTracks(listOf(track))
                assertEquals(name, db.playlistTracksForQueue(linked).single().id)
                graph.library.deletePlaylist(linked)
                // The same MediaStore id on a different device may refer to a different file.
                db.upsertTracks(listOf(track.copy(available = false, title = "Different")))
                val empty = restored(0)
                assertTrue(graph.db.aiRecords().playlistSongs(empty).isEmpty())
                assertEquals("Different", db.track(track.id)?.title)
            } finally {
                graph.library.playlists.first().filter { it.name.startsWith(name) }.forEach {
                    graph.library.deletePlaylist(it.id)
                }
                db.deleteTrack(track.id)
                file.delete()
            }
        }

    @Test fun v6SettingsRemainReadableAndPluginPreferencesNeedOptInOnBothEnds(): Unit = runBlocking(Dispatchers.IO) {
        val store = graph.scripts.store
        store.awaitReady()
        val id = "batch-workspace"
        fun current() = store.installed.value.single { it.manifest.id == id }
        val initial = current()
        val saved = File.createTempFile("configuration", ".zip", app.cacheDir)
        val old = File.createTempFile("configuration-v6", ".zip", app.cacheDir)
        try {
            store.pin(id, !initial.pinned)
            graph.archive.export(Uri.fromFile(saved), plugins = true)
            ZipFile(saved).use { zip ->
                ZipOutputStream(old.outputStream()).use { stream ->
                    for (entry in zip.entries()) {
                        stream.putNextEntry(ZipEntry(entry.name))
                        zip.getInputStream(entry).use { input ->
                            if (entry.name == "manifest.json") {
                                val manifest = JSONObject(input.bufferedReader().readText())
                                val prefs = manifest.getJSONObject("userPreferences")
                                val plugins = prefs.getJSONArray("plugins")
                                assertTrue(plugins.length() > 0)
                                assertFalse(plugins.toString().contains("permissions"))
                                prefs.remove("plugins")
                                manifest.put("version", 6)
                                stream.write(manifest.toString().toByteArray())
                            } else input.copyTo(stream)
                        }
                        stream.closeEntry()
                    }
                }
            }
            store.pin(id, initial.pinned)
            graph.archive.restore(Uri.fromFile(old), plugins = true)
            assertEquals(initial, current())
            graph.archive.restore(Uri.fromFile(saved))
            assertEquals(initial, current())
            graph.archive.restore(Uri.fromFile(saved), plugins = true)
            assertEquals(initial.copy(pinned = !initial.pinned), current())
        } finally {
            store.pin(id, initial.pinned)
            saved.delete()
            old.delete()
        }
    }
}
