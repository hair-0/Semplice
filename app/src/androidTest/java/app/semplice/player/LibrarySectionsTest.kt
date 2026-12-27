package app.semplice.player

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.ListeningDay
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySectionsTest {
    @Test fun playlistSearchSectionsAndSelectionStayInSync() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val repo = LibraryRepository(context, db)
            val names = listOf("Alpha", "Another", "Beta", "Zebra", "小夜曲")
            val tracks = names.mapIndexed { i, name -> Track("item-$i", "content://test/$i", title = name, artist = "QA") }
            db.library().upsertTracks(tracks)
            val id = repo.createPlaylist("QA")
            tracks.forEach { repo.addToPlaylist(id, it.id) }
            val selection = TrackSelection(TrackFilter.PLAYLIST, id.toString(), order = TrackOrder.TITLE)
            repo.togglePin(selection.scope, "item-3")
            assertEquals(mapOf("A" to 1, "B" to 3, "X" to 4), repo.collectionAlphabet(selection).first())
            assertEquals(listOf("Beta"), repo.queueTracks(selection.copy(query = "beta")).map(Track::title))
            assertEquals(emptyList<String>(), repo.queueTracks(selection.copy(query = "%")).map(Track::title))
            repo.removePlaylistMembers(id, setOf("item-0", "item-1"))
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
