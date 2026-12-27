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

    @Test fun aScheduledPlaylistMustContainAtLeastOneAvailableLocalFile(): Unit = runBlocking {
        val database = database()
        try {
            val library = database.library()
            val local = Track("local", "content://test/song", title = "One")
            val list = library.createPlaylist(Playlist(name = "Mixed"))
            val songs = listOf(local, local.copy(id = "missing", available = false),
                local.copy(id = "plugin:example"), local.copy(id = "stream", uri = "https://example.invalid/track"))
            library.upsertTracks(songs)
            library.addPlaylistEntries(songs.mapIndexed { index, track -> PlaylistEntry(list, track.id, index) })
            assertEquals(listOf(AlarmPlaylist(list, "Mixed", 1)), library.alarmPlaylists().first())
            assertTrue(library.alarmAvailable(null, list).first())
            for (song in songs) assertEquals(song == local, library.alarmAvailable(song.id, null).first())
            library.upsertTracks(listOf(local.copy(available = false)))
            assertEquals(0, library.alarmPlaylists().first().single().count)
            assertFalse(library.alarmAvailable(null, list).first())
            assertFalse(library.alarmAvailable(local.id, null).first())
        } finally { database.close() }
    }

    @Test fun smartRulesUseOnlyAvailableLocalFilesAndRespectAllConditions(): Unit = runBlocking {
        val database = database()
        try {
            val first = Track("one", "content://sample/one", title = "One", artist = "艾达", album = "1% Mix")
            val other = first.copy(id = "two", uri = "content://sample/two", artist = "Bob")
            val remote = first.copy(id = "plugin:example-id", uri = "invalid")
            val missing = first.copy(id = "missing", available = false)
            database.library().upsertTracks(listOf(first, other, missing, remote))
            database.library().addFavorite(Favorite(first.id))
            database.languages().update(listOf(TrackLanguages(first.id, "", "zh-Hans", "", "en", "")))
            database.organizing().saveRecordingDetails(RecordingDetails(first.id, 2024, 5, "test"))
            val today = LocalDate.now().toEpochDay()
            database.listening().save(ListeningDay("last", today-1, first.id, "One", "艾达", "1% Mix", 30_000, 1))
            val rule = SmartRule("r", "Smart", "1%", "艾达", "zh", 2023, 2024, 1, 2, true)
            val dao = database.features()
            assertEquals(listOf("one"), dao.smartIds(rule, today))
            for (example in listOf(rule, SmartRule("all", "All"), rule.copy(language = "ja"),
                rule.copy(artist = "%"), rule.copy(minPlays = 2), rule.copy(recentDays = 1))) {
                assertEquals(dao.smartIds(example, today).size, dao.smartCount(example, today))
            }
            assertEquals(emptyList<String>(), dao.smartIds(rule.copy(language = "ja"), today))
            assertEquals(emptyList<String>(), dao.smartIds(rule.copy(recentDays = 1), today))
            assertEquals(emptyList<String>(), dao.smartIds(rule.copy(minPlays = 2), today))
            assertEquals(setOf("one", "two"), dao.smartIds(SmartRule("s", "All"), today).toSet())
            assertEquals(0L, dao.mixPool(today, false).first { it.id == first.id }.plays)
            assertEquals(1L, dao.mixPool(today, true).first { it.id == first.id }.plays)
            val queue = QueueSet("q", "Duplicates", 0, 5000, true, 1, 0)
            dao.saveQueue(queue)
            dao.addMembers(List(2) { i -> QueueMember("q", i, "one", 1-i) })
            assertEquals(listOf(1,0), dao.members(queue.id).map { it.playOrder })
            dao.deleteQueue(queue.id)
            assertTrue(dao.members(queue.id).isEmpty())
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

    @Test fun hourlyOptInAndClearFenceQueuedSamplesWithoutChangingDays(): Unit = runBlocking {
        val db = database()
        val unique = "insights-test-" + UUID.randomUUID()
        val sandbox = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(unique, Context.MODE_PRIVATE)
        }
        val insights = LocalInsights(sandbox, db)
        val zone = ZoneId.of("UTC")
        val tomorrow = LocalDate.now(zone).plusDays(1)
        val day = tomorrow.toEpochDay()
        val time = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli()
        val row = ListeningDay("sample", day, "one", "Song", "", "", 1000, 0)
        assertFalse(insights.options.value.hourly)
        assertFalse(insights.options.value.dailyMix)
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

    @Test fun dailyMixRepairsMissingSongsAndClearsIndependently(): Unit = runBlocking {
        val db = database()
        val unique = "mix-test-" + UUID.randomUUID()
        val sandbox = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(unique, Context.MODE_PRIVATE)
        }
        val insights = LocalInsights(sandbox, db)
        val date = LocalDate.parse("2024-02-29")
        val songs = List(26) { i ->
            Track("track-" + i, "content://sample/" + i, title = "Mix " + i, artist = "Artist " + (i % 13))
        }
        try {
            db.library().upsertTracks(songs.take(2))
            assertTrue(insights.suggestions(true, date).isEmpty())
            insights.dailyMix(true)
            val prefs = context.getSharedPreferences(unique, Context.MODE_PRIVATE)
            check(prefs.edit().putString("hours", "true").putInt("suggestions", 24).commit())
            val reopened = LocalInsights(sandbox, db)
            assertEquals(InsightOptions(hourly = false, dailyMix = true), reopened.options.value)
            val original = reopened.suggestions(false, date)
            assertTrue(prefs.all["suggestions"] is String)
            assertEquals(2, original.size)
            assertEquals(original, LocalInsights(sandbox, db).suggestions(false, date))
            db.library().upsertTracks(songs.drop(2))
            assertEquals(original, insights.suggestions(false, date))
            val updated = insights.suggestions(false, date, refresh = true)
            assertEquals(24, updated.size)
            db.library().deleteTrack(updated.first().id)
            val replaced = insights.suggestions(false, date)
            assertEquals(24, replaced.size)
            assertTrue(replaced.none { it.id == updated.first().id })
            val next = insights.suggestions(false, date.plusDays(1))
            assertNotEquals(replaced, next)
            insights.hourly(true)
            insights.dailyMix(false)
            assertFalse(context.getSharedPreferences(unique, Context.MODE_PRIVATE).contains("suggestions"))
            assertTrue(insights.suggestions(false, date).isEmpty())
            assertTrue(insights.options.value.hourly)
        } finally {
            db.close()
            context.deleteSharedPreferences(unique)
        }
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
