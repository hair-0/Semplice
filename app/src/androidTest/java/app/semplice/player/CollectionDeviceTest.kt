package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.library.*
import app.semplice.player.script.BatchTasks
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CollectionDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun database() = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()

    @Test fun alarmsRequireAnAvailableLocalFile(): Unit = runBlocking {
        val database = database()
        try {
            val library = database.library()
            val local = Track("local", "content://test/song", title = "One")
            val songs = listOf(local, local.copy(id = "missing", available = false),
                local.copy(id = "plugin:example"), local.copy(id = "stream", uri = "https://example.invalid/track"))
            library.upsertTracks(songs)
            for (song in songs) assertEquals(song == local, library.alarmAvailable(song.id).first())
            library.upsertTracks(listOf(local.copy(available = false)))
            assertFalse(library.alarmAvailable(local.id).first())
        } finally { database.close() }
    }

    @Test fun largePlaylistKeepsDisplayedOrderAndRollsBackWhenTheLastPageChanged(): Unit = runBlocking {
        val db = database()
        try {
            val library = LibraryRepository(context, db)
            val tracks = List(1_035) { i ->
                Track("local-$i", "content://sample/$i", title = "Song $i", artist = "Test", album = "Test")
            }
            db.library().upsertTracks(tracks)
            val ids = tracks.map { it.id }.reversed()
            val target = library.createSelectionPlaylist("Reviewed order", ids)
            assertEquals(ids, db.aiRecords().playlistSongs(target))

            suspend fun rejected(selection: List<String>) {
                try {
                    library.createSelectionPlaylist("Should roll back", selection)
                    fail("A stale or duplicated result must not create a partial playlist")
                } catch (_: PlaylistSelectionChanged) { }
                assertEquals(listOf(target), db.library().playlists().first().map { it.id })
                assertEquals(ids, db.aiRecords().playlistSongs(target))
            }
            rejected(ids + ids.first())
            rejected(ids + "absent")
            db.library().upsertTracks(listOf(tracks.first().copy(available = false)))
            rejected(ids)
        } finally { db.close() }
    }

    @Test fun playlistBatchesKeepOrderAndNeverPartiallyAddAStaleSelection(): Unit = runBlocking {
        val db = database()
        try {
            val library = LibraryRepository(context, db)
            val tracks = List(1_001) { Track("id-$it", "content://sample/$it", title = "Song $it") }
            db.library().upsertTracks(tracks)
            val selection = TrackSelection()
            val ids = library.selectionIds(selection)
            val list = library.createPlaylist("Batch")
            assertEquals(ids.size to 0, library.addBatchToPlaylist(list, null, selection, ids.toSet()))
            assertEquals(ids, db.aiRecords().playlistSongs(list))
            assertEquals(0 to ids.size, library.addBatchToPlaylist(list, null, selection, ids.toSet()))
            assertTrue(runCatching { library.addBatchToPlaylist(null, "Stale", selection, ids.toSet() + "gone") }.isFailure)
            assertEquals(list, library.playlists.first().single().id)
            library.removePlaylistMembers(list, ids.drop(2).toSet())
            assertEquals(ids.take(2), db.aiRecords().playlistSongs(list))
            library.setPlaylistStar(list, true)
            library.managePlaylists(setOf(list), removeStarsOnly = true)
            assertFalse(library.playlists.first().single().starred)
            library.managePlaylists(setOf(list), removeStarsOnly = false)
            assertTrue(db.aiRecords().playlistSongs(list).isEmpty())
            assertEquals(ids.size, library.count.first())
        } finally { db.close() }
    }

    @Test fun savingAPlayingOnlineSongDoesNotOverwriteAnExistingLibraryRow(): Unit = runBlocking {
        val db = database()
        try {
            val library = LibraryRepository(context, db)
            val original = Track("plugin:bilibili:BV1r7411p7R4:123", "content://local/123", title = "Edited",
                artist = "Saved", durationMs = 90_000, size = 19_000, available = true)
            db.library().upsertTracks(listOf(original))
            val playing = app.semplice.player.playback.QueueSong(original.id, "Short", "", "")
            val playlist = library.createPlaylist("Playing")
            repeat(2) { library.savePlayingToPlaylist(playing, playlist, null) }
            assertEquals(original, db.library().track(original.id))
            assertEquals(listOf(original.id), db.aiRecords().playlistSongs(playlist))
        } finally { db.close() }
    }

    @Test fun hourlyOptInAndClearFenceQueuedSamplesWithoutChangingDays(): Unit = runBlocking {
        val db = database()
        val unique = "insights-test-" + UUID.randomUUID()
        val sandbox = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(unique, Context.MODE_PRIVATE)
        }
        val preferences = sandbox.getSharedPreferences(unique, Context.MODE_PRIVATE)
        preferences.edit().putBoolean("mix", true).putString("suggestions", "obsolete").commit()
        val insights = LocalInsights(sandbox, db)
        assertFalse(preferences.contains("mix"))
        assertFalse(preferences.contains("suggestions"))
        val zone = ZoneId.of("UTC")
        val tomorrow = LocalDate.now(zone).plusDays(1)
        val day = tomorrow.toEpochDay()
        val time = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli()
        val row = ListeningDay("sample", day, "one", "Song", "", "", 1000, 0)
        assertFalse(insights.options.value.hourly)
        insights.record(row, time, time+1000, zone, true)
        insights.hourly(true)
        insights.record(row.copy(elapsed = 2000), time+1000, time+2000, zone, true)
        insights.hourly(false, clear = true)
        insights.hourly(true)
        insights.record(row.copy(elapsed = 3000), time+2000, time+3000, zone, false)
        insights.record(row.copy(elapsed = 4000), time+3000, time+4000, zone, true)
        insights.hourly(false)
        val consumer = launch { insights.consume { error("Write failed") } }
        try {
            withTimeout(30_000) { db.listening().daily(day,day).first { it.singleOrNull()?.elapsed == 4000L } }
            assertEquals(listOf(ListeningHour(day,0,1000)), db.features().hours(day,day))
            insights.hourly(false, clear = true)
            assertTrue(db.features().hours(day,day).isEmpty())
            assertEquals(4000L, db.listening().daily(day,day).first().single().elapsed)
        } finally {
            consumer.cancelAndJoin()
            db.close()
            context.deleteSharedPreferences(unique)
        }
    }

    @Test fun partialSidecarIsDurableAndOnlyAnExplicitMirrorCanRetry(): Unit = runBlocking {
        val db = database()
        try {
            val tasks = BatchTasks(db)
            val job = buildJsonObject {
                putJsonArray("ids") { add("one") }
                putJsonArray("tasks") { add("format") }
                put("sidecar", true); put("song", 0); put("step", 0)
            }
            val batch = tasks.handle(buildJsonObject {
                put("op", "create"); put("title", "test"); put("job", job)
            }).jsonPrimitive.content
            val input = buildJsonObject {
                put("batch", batch); put("id", "one"); put("ordinal", 0)
                put("writeBack", true); put("receipt", true)
            }
            tasks.write(input, "lyrics.propose") {
                buildJsonObject { put("location", "app"); put("sidecarIssue", "ACCESS") }
            }
            tasks.handle(buildJsonObject { put("op", "fail"); put("id", batch); put("ordinal", 0) })
            assertEquals("partial", db.features().step(batch, 0)?.state)
            assertEquals("ACCESS", db.features().step(batch, 0)?.problem)
            val recreated = BatchTasks(db)
            var calls = 0
            assertTrue(runCatching {
                recreated.write(input, "lyrics.propose") { calls++; JsonPrimitive(true) }
            }.isFailure)
            val retry = JsonObject(input + ("mirrorCurrent" to JsonPrimitive(true)))
            assertTrue(runCatching {
                recreated.write(retry, "lyrics.propose") { error("user cancelled") }
            }.isFailure)
            assertEquals("partial", db.features().step(batch, 0)?.state)
            repeat(2) {
                recreated.write(retry, "lyrics.propose") {
                    calls++
                    buildJsonObject { put("location", "app+sidecar") }
                }
            }
            assertEquals(1, calls)
            assertEquals("done", db.features().step(batch, 0)?.state)
        } finally { db.close() }
    }

    @Test fun batchWriteIsIdempotentAcrossHostRecreation(): Unit = runBlocking {
        val db = database()
        try {
            val tasks = BatchTasks(db)
            val job = buildJsonObject {
                putJsonArray("ids") { add("one") }
                putJsonArray("tasks") { add("metadata") }
                put("song", 0); put("step", 0)
            }
            val batch = tasks.handle(buildJsonObject {
                put("op","create"); put("title","test"); put("job",job)
            }).jsonPrimitive.content
            val input = buildJsonObject { put("batch",batch); put("id","one"); put("ordinal",0) }
            var calls = 0
            // Neither a provider nor an updated job may widen a reviewed app-only operation.
            for (key in listOf("writeBack", "artwork")) {
                val changed = JsonObject(input + (key to JsonPrimitive(true)))
                assertTrue(runCatching { tasks.write(changed) { calls++; JsonPrimitive(true) } }.isFailure)
            }
            assertTrue(runCatching {
                tasks.write(input, "lyrics.propose") { calls++; JsonPrimitive(true) }
            }.isFailure)
            assertNull(db.features().step(batch, 0))
            assertTrue(runCatching {
                tasks.handle(buildJsonObject {
                    put("op", "save"); put("id", batch); put("state", "running")
                    put("job", JsonObject(job + ("writeBack" to JsonPrimitive(true)) + ("batch" to JsonPrimitive(batch))))
                })
            }.isFailure)
            tasks.write(input) { calls++; JsonPrimitive(true) }
            BatchTasks(db).write(input) { calls++; JsonPrimitive(true) }
            assertEquals(1, calls)
            assertEquals("done", db.features().step(batch,0)?.state)
            assertTrue(runCatching {
                tasks.write(JsonObject(input + ("id" to JsonPrimitive("two")))) { error("Should be rejected") }
            }.isFailure)
            tasks.handle(buildJsonObject { put("op","delete"); put("id",batch) })
            assertTrue(db.features().steps(batch).isEmpty())
            assertNull(db.features().task(batch))
        } finally { db.close() }
    }
}
