package app.semplice.player

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.info.*
import app.semplice.player.library.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InfoDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private fun database() = Room.inMemoryDatabaseBuilder(app,SempliceDatabase::class.java).build()

    @Test fun aliasesSplitUndoStatisticsAndPortableDecisions() = runBlocking(Dispatchers.IO) {
        val db = database()
        try {
            val profiles = MusicInfoRepository(app,db,app.sempliceGraph.settings)
            val library = LibraryRepository(app,db)
            val a = Track("a","content://fake/one",title="One",artist="Artist",album="Moon",albumKey=albumKey("Moon","Artist"))
            val b = Track("b","content://fake/two",artist="歌手",album="月",albumKey=albumKey("月","歌手"),title="Two")
            val c = Track("c","content://fake/three",title="Another",artist="Artist",album="Moon",albumKey=albumKey("Moon","Artist"))
            db.library().upsertTracks(listOf(a,b,c))
            val identity = rawIdentity(ARTIST,"Artist")
            assertTrue(runCatching { profiles.bind(listOf(a.copy(artist="Changed"),b),identity) }.isFailure)
            profiles.bind(listOf(a,b.copy(searchKey="old index")),identity)
            val artist = TrackSelection(TrackFilter.ARTIST,identity.uid)
            assertEquals(setOf("a","b"),library.queueTracks(artist).map { it.id }.toSet())
            assertEquals(setOf("a","b"),library.queueTracks(TrackSelection(query="歌手")).map { it.id }.toSet())
            assertEquals(2,library.groups(TrackFilter.ARTIST).first().size)
            assertEquals(b,db.library().track("b"))
            listOf(a,b).forEach { db.listening().save(ListeningDay(it.id,1,it.id,it.title,it.artist,it.album,30,1)) }
            assertEquals(60L,db.listening().totals(1,"artist").first().single().elapsed)
            profiles.split(a, ARTIST, identity.uid)
            assertEquals("b",library.queueTracks(artist).single().id)
            assertEquals(identity.uid, db.info().link("a",ARTIST)?.excluded)
            profiles.undoLast()
            assertEquals(2,library.queueTracks(artist).size)
            profiles.bind(listOf(a,b),rawIdentity(ALBUM,"Moon"))
            assertEquals(2,library.groups(TrackFilter.ALBUM).first().size)
            val backup=profiles.backup()
            assertEquals(4,backup.decisions.size)
            assertFalse(Json.encodeToString(backup).contains("content://"))
            db.library().deleteTrack(b.id)
            db.library().upsertTracks(listOf(b.copy(id="moved")))
            profiles.restore(backup)
            assertEquals(setOf("a","moved"),library.queueTracks(artist).map { it.id }.toSet())
        } finally { db.close() }
    }

    @Test fun offlineAndCacheNeverRequestAnArtistOrAlbumBehindTheUsersBack() = runBlocking(Dispatchers.IO) {
        val db=database()
        try {
            val repo=MusicInfoRepository(app,db,app.sempliceGraph.settings)
            var calls=0
            val test: suspend MusicInfoProvider.() -> InfoPage = { calls++; InfoPage(about="Data") }
            assertNull(repo.load("subject",false,false,test).page)
            assertEquals(0,calls)
            repo.load("subject",false,true,test)
            assertEquals("Data",repo.load("subject",false,true,test).page?.about)
            assertEquals("Data",repo.load("subject",true,false,test).page?.about)
            assertEquals(1,calls)
            val stale=repo.load("subject",true,true) { error("offline") }
            assertTrue(stale.failed && stale.stale)
            assertEquals("Data",stale.page?.about)
            repo.clear()
            assertNull(repo.load("subject",false,false,test).page)
        } finally { db.close() }
    }
}
