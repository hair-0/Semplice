package app.semplice.player

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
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

    @Test fun collectionTransferRetainsOrderAndResolvesNameClashes(): Unit = runBlocking(Dispatchers.IO) {
        val name = "transfer-" + UUID.randomUUID()
        val data = File(app.cacheDir, "$name.audio").apply { writeText(name) }
        val target = File(app.cacheDir, "$name.zip")
        val dao = graph.db.features()
        val library = graph.db.library()
        val archive = graph.archive.library
        val id = "song-$name"
        val next = "moved-$name"
        val track = Track(id, Uri.fromFile(data).toString(), title = name, artist = "Fixture", size = data.length())
        val rule = SmartRule(name, name, query = name, minPlays = 4)
        val queue = QueueSet(name, name, current = 2, atMs = 321, shuffle = true, repeatMode = 2, created = 42)
        val entries = listOf(
            QueueMember(name, 0, id, 2), QueueMember(name, 1, "gone", 0), QueueMember(name, 2, id, 1),
        )
        try {
            library.upsertTracks(listOf(track))
            dao.saveRule(rule)
            dao.saveQueue(queue)
            dao.addMembers(entries)
            archive.export(Uri.fromFile(target), BackupOptions(config = false, playlists = false,
                metadata = false, lyrics = false, art = false, collections = true))
            ZipFile(target).use { zip ->
                assertTrue(zip.entries().asSequence().any { it.name.matches(Regex("""queue-\d+\.jsonl""")) })
                assertNull(zip.getEntry("settings.zip"))
                assertNull(zip.getEntry("listening.jsonl"))
            }
            library.deleteTrack(id)
            library.upsertTracks(listOf(track.copy(id = next, title = "Moved")))
            val preview = archive.inspect(Uri.fromFile(target))
            try {
                assertTrue(preview.smartCount > 0 && preview.queueCount > 0)
                archive.restore(preview, emptyMap(), replace = false)
                val copy = dao.queues().first().single { it.title == "$name (2)" }
                assertNotEquals(name, copy.id)
                assertEquals(queue.copy(id = copy.id, title = copy.title, current = 1), copy)
                assertEquals(listOf(next, next), dao.members(copy.id).map { it.mediaId })
                assertEquals(listOf(1, 0), dao.members(copy.id).map { it.playOrder })
                val duplicate = dao.smartRules().first().single { it.name == "$name (2)" }
                assertEquals(rule.copy(id = duplicate.id, name = duplicate.name), duplicate)
                assertEquals(entries, dao.members(name))
            } finally { preview.discard() }
            assertNull(archive.progress.value)
        } finally {
            dao.queues().first().filter { it.title.startsWith(name) }.forEach { dao.deleteQueue(it.id) }
            dao.smartRules().first().filter { it.name.startsWith(name) }.forEach { dao.deleteRule(it.id) }
            library.deleteTrack(id)
            library.deleteTrack(next)
            target.delete()
            data.delete()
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
