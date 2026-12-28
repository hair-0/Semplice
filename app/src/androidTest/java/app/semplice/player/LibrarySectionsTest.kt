package app.semplice.player

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.ListeningDay
import app.semplice.player.data.RecordingDetails
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySectionsTest {
    @Test fun reviewedFieldsCommitTogetherAndStaleProposalsLeaveTheLibraryAlone() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val repo = LibraryRepository(context, db)
            val song = Track("test", "content://fixture/test", title = "Title", artist = "A".repeat(300), album = "Album")
            db.library().upsertTracks(listOf(song))
            val first = RecordingDetails(song.id, 2001, 5, "fixture")
            assertTrue(repo.saveReviewedMetadata(song, null, song.tags(), first))
            assertNull(db.library().overrideFor(song.id))
            val next = first.copy(releaseYear = 2003)
            val edit = song.tags().copy(album = "Preview")
            assertFalse(repo.saveReviewedMetadata(song, null, edit, next))
            assertEquals(song, db.library().track(song.id))
            assertEquals(first, db.organizing().recordingDetailsNow(song.id))
            assertTrue(repo.saveReviewedMetadata(song, first, edit, next))
            assertEquals(edit, db.library().track(song.id)?.tags())
            val override = requireNotNull(db.library().overrideFor(song.id))
            assertNull(override.title)
            assertNull(override.artist)
            assertEquals("Preview", override.album)
            assertFalse(repo.saveReviewedMetadata(song, next, song.tags(), first))
            assertEquals(next, db.organizing().recordingDetailsNow(song.id))
            assertEquals(edit, db.library().track(song.id)?.tags())
            // A later file-only artist change must retain the app-only album.
            repo.saveMetadata(song.id, TrackTags("Unapproved", "Artist", "Unapproved"), written = true,
                writtenFields = setOf("ARTIST"))
            assertEquals(edit.copy(artist = "Artist"), db.library().track(song.id)?.tags())
            assertEquals("Preview", db.library().overrideFor(song.id)?.album)

            // Even overrides equal to today's on-disk value must survive an unrelated edit.
            val pinned = TrackTags("Title", "Artist", "Album")
            val local = requireNotNull(repo.saveMetadata(song.id, pinned))
            assertTrue(repo.saveReviewedMetadata(local, next, pinned.copy(album = "Other"), next))
            val saved = requireNotNull(db.library().overrideFor(song.id))
            assertEquals("Title", saved.title)
            assertEquals("Artist", saved.artist)
            assertEquals("Other", saved.album)
        } finally { db.close() }
    }

    @Test fun undoChecksTheLatestMetadataAndRollsBackIfHistoryRemovalFails() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val repo = LibraryRepository(context, db)
            val song = Track("undo", "content://fixture/undo", title = "Before", artist = "A".repeat(320))
            db.library().upsertTracks(listOf(song))
            val original = LibraryRepository.MetadataSnapshot(song.uri, song.tags(), null, null)
            val details = RecordingDetails(song.id, 2002, 4, "local")
            val proposal = song.tags().copy(title = "After")
            assertTrue(repo.saveReviewedMetadata(song, null, proposal, details))
            val edited = LibraryRepository.MetadataSnapshot(song.uri, proposal, db.library().overrideFor(song.id), details)
            val failed = runCatching {
                repo.restoreMetadata(song.id, edited, original) { error("fixture history deletion failed") }
            }
            assertEquals("fixture history deletion failed", failed.exceptionOrNull()?.message)
            assertEquals(edited.tags, db.library().track(song.id)?.tags())
            assertEquals(edited.override, db.library().overrideFor(song.id))
            assertEquals(edited.details, db.organizing().recordingDetailsNow(song.id))
            val newer = details.copy(releaseYear = 2021)
            db.organizing().saveRecordingDetails(newer)
            var removed = false
            assertTrue(runCatching { repo.restoreMetadata(song.id, edited, original) { removed = true } }.isFailure)
            assertFalse(removed)
            assertEquals(newer, db.organizing().recordingDetailsNow(song.id))
            repo.restoreMetadata(song.id, edited.copy(details = newer), original) { removed = true }
            assertTrue(removed)
            assertEquals(song.tags(), db.library().track(song.id)?.tags())
            assertNull(db.library().overrideFor(song.id))
            assertNull(db.organizing().recordingDetailsNow(song.id))
        } finally { db.close() }
    }

    @Test fun favoritesSearchSectionsAndSelectionStayInSync() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val repo = LibraryRepository(context, db)
            val names = listOf("Alpha", "Another", "Beta", "Zebra", "小夜曲")
            val tracks = names.mapIndexed { i, name -> Track("item-$i", "content://test/$i", title = name, artist = "QA") }
            db.library().upsertTracks(tracks)
            tracks.forEach { db.library().addFavorite(app.semplice.player.library.Favorite(it.id)) }
            val selection = TrackSelection(TrackFilter.FAVORITES, order = TrackOrder.TITLE)
            repo.togglePin(selection.scope, "item-3")
            assertEquals(mapOf("A" to 1, "B" to 3, "X" to 4), repo.collectionAlphabet(selection).first())
            assertEquals(listOf("Beta"), repo.queueTracks(selection.copy(query = "beta")).map(Track::title))
            assertEquals(emptyList<String>(), repo.queueTracks(selection.copy(query = "%")).map(Track::title))
            tracks.take(2).forEach { db.library().deleteFavorite(app.semplice.player.library.Favorite(it.id)) }
            assertEquals(mapOf("B" to 1, "X" to 2), repo.collectionAlphabet(selection).first())
            val ids = repo.queueTracks(selection).map(Track::id)
            assertEquals(3, ids.size)
            assertEquals(ids, repo.selectionIds(selection))
            assertEquals(-1, repo.rankOf("item-0", selection))
            assertEquals(0, repo.rankOf("item-3", selection))
            assertEquals(3, repo.selectionCount(selection).first())
            assertEquals(ids.take(2), repo.selectionIds(selection, 2))
            assertEquals(ids.takeLast(1), repo.selectionIds(selection, 2, 2))
            assertEquals(emptyList<String>(), repo.selectionIds(selection, 1, 3))
            val filtered = selection.copy(query = "bet")
            assertEquals(listOf("item-2"), repo.selectionIds(filtered))
            assertEquals(1, repo.selectionCount(filtered).first())
            assertEquals(5, repo.queueTracks(TrackSelection()).size)
        } finally { db.close() }
    }

    @Test fun chineseAndLatinKeysStayConsistentAcrossWorkersAndCopiedTracks() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val repo = LibraryRepository(context, db)
            val selection = TrackSelection(query = "音乐")
            val tasks = List(8) { n ->
                async(Dispatchers.Default) {
                    val title = if (n % 2 == 0) "音樂" else "音乐"
                    List(10) { searchScript(title) to alphabetSortKey(title).first() }
                }
            }
            assertEquals(setOf("音乐" to 'Y'), tasks.awaitAll().flatten().toSet())
            val initial = Track("changed", "content://test/a", title = "Alpha", artist = "Zulu")
            val copy = initial.copy(title = "音樂", artist = "Étude")
            db.library().upsertTracks(listOf(copy, Track("x", "content://test/x", title = "Jazz", artist = "Fox")))
            val actual = requireNotNull(db.library().track(copy.id))
            assertEquals("音乐\nétude\n", actual.searchKey)
            assertEquals('Y', actual.titleSort.first())
            assertEquals('E', actual.artistSort.first())
            assertEquals(1, repo.selectionCount(selection).first())
            assertEquals(listOf("changed"), repo.selectionIds(selection))
            assertEquals(mapOf("Y" to 0), repo.collectionAlphabet(selection).first())
            assertEquals(1, repo.rankOf(copy.id, TrackSelection(order = TrackOrder.TITLE)))
            assertEquals(0, repo.rankOf(copy.id, TrackSelection(order = TrackOrder.ARTIST)))
        } finally { db.close() }
    }

    @Test fun fastPathsPreserveTiesAndExcludeMissingTracks() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val repo = LibraryRepository(context, db)
            fun track(id: String, title: String, artist: String, added: Long) =
                Track(id, "content://test/$id", title = title, artist = artist, dateAdded = added)
            db.library().upsertTracks(listOf(
                track("5", "AAA", "A", 10).copy(available = false),
                track("4", "C", "A", 1), track("3", "A", "X", 1),
                track("2", "B", "D", 2), track("1", "B", "D", 2),
            ))
            val expected = mapOf(TrackOrder.TITLE to "3124", TrackOrder.ARTIST to "4123", TrackOrder.RECENT to "1234")
            for ((order, sequence) in expected) {
                val selection = TrackSelection(order = order)
                val ids = sequence.map { it.toString() }
                assertEquals(ids, repo.selectionIds(selection))
                assertEquals(ids, repo.queueTracks(selection).map(Track::id))
                for ((index, id) in ids.withIndex()) {
                    assertEquals(index, repo.rankOf(id, selection))
                    assertEquals(ids.drop(index).take(2), repo.selectionIds(selection, 2, index))
                }
                assertEquals(emptyList<String>(), repo.selectionIds(selection, 0))
                assertEquals(emptyList<String>(), repo.selectionIds(selection, 40, Int.MAX_VALUE))
                assertEquals(-1, repo.rankOf("5", selection))
                assertEquals(-1, repo.rankOf("unknown", selection))
                val search = selection.copy(query = "B")
                assertEquals(repo.queueTracks(search).map(Track::id).drop(1), repo.selectionIds(search, 2, 1))
            }
        } finally { db.close() }
    }

    @Test fun chartSelectionLimitsRankingToTheTappedDates() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val dao = db.listening()
            (1L..5).forEach { dao.save(ListeningDay("play", it, "song", "title", "artist", "album", 500L, 1)) }
            assertEquals(1500L, dao.totals(2, "track", 4).first().single().elapsed)
            assertEquals(1, dao.totals(3, "artist", 3).first().single().plays)
        } finally { db.close() }
    }
}
