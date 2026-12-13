package app.semplice.player

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.ListeningDay
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.*
import kotlinx.coroutines.Dispatchers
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
            assertEquals(3, repo.queueTracks(selection).size)
            assertEquals(5, repo.queueTracks(TrackSelection()).size)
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
