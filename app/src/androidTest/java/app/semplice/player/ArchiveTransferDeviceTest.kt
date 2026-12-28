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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveTransferDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val graph get() = app.sempliceGraph

    @Test fun legacyImportSkipsRetiredDataAndKeepsTrackFavorites(): Unit = runBlocking(Dispatchers.IO) {
        val id = "legacy-" + UUID.randomUUID()
        val file = File(app.cacheDir, "$id.zip")
        val library = graph.db.library()
        val archive = graph.archive.library
        val track = Track(id, "content://test/$id", title = "Moved $id", artist = "Manual")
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
                    "lists":[{"id":7,"name":"Retired","members":["old"],"starred":true}],"favorites":["old"],
                    "online":[],"ranks":[],"modes":[{"scope":"track:PLAYLIST:7","order":"CUSTOM"}],
                    "profiles":null,"artists":[],"history":[],"study":{},"rules":[{"id":"r"}],"queues":[{"id":"q"}]}""")
                record("songs.jsonl", """{"id":"old","tags":{"title":"Other $id","artist":"QA","album":""},"duration":0,"fingerprint":null}""" + "\n")
                record("queue-0.jsonl", "{}\n")
            }
            val preview = archive.inspect(Uri.fromFile(file))
            try {
                assertTrue(preview.skippedCollections)
                assertTrue(preview.matches.single().candidates.isEmpty())
                val found = archive.findLocal(id).single()
                assertTrue(runCatching { archive.restore(preview, mapOf("old" to id), false) }.isFailure)
                val changed = track.copy(title = "Changed $id")
                library.upsertTracks(listOf(changed))
                assertTrue(runCatching {
                    archive.restore(preview, mapOf("old" to id), false, mapOf("old" to found))
                }.isFailure)
                assertFalse(library.isFavorite(id))
                archive.restore(preview, mapOf("old" to id), false, mapOf("old" to changed))
                assertTrue(library.isFavorite(id))
                assertFalse(graph.db.aiRecords().modes().any { retiredScope(it.scope) })
            } finally { preview.discard() }
            archive.export(Uri.fromFile(file), BackupOptions(config = false, lyrics = false, metadata = false, art = false))
            ZipFile(file).use { zip ->
                assertFalse(zip.entries().asSequence().any { it.name.startsWith("queue-") || it.name.startsWith("playlist-") })
                val index = JSONObject(zip.getInputStream(zip.getEntry("library.json")).bufferedReader().use { it.readText() })
                assertEquals(0, index.getJSONArray("lists").length())
                assertFalse(index.has("rules") || index.has("queues"))
            }
        } finally {
            library.deleteFavorite(Favorite(id))
            library.deleteTrack(id)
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
