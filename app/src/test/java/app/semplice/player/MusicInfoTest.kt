package app.semplice.player

import app.semplice.player.info.*
import app.semplice.player.design.infoSuggestions
import app.semplice.player.library.LibraryGroup
import app.semplice.player.library.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.ConcurrentLinkedQueue

class MusicInfoTest {
    private val artist = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    private val group = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    private val edition = "cccccccc-cccc-cccc-cccc-cccccccccccc"

    @Test fun publicSourcesRespectConsentAndOnlyRequestTheOpenedArtist() = runBlocking {
        val calls = ConcurrentLinkedQueue<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            calls += req
            val body = when (req.url.host) {
                "musicbrainz.org" -> """{"artists":[{"id":"$artist","name":"Opened artist"}]}"""
                "itunes.apple.com" -> """{"results":[{"artistId":41,"artistName":"Opened artist"}]}"""
                else -> "{}"
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("OK").code(200)
                .body(body.toResponseBody()).build()
        }.build()
        var consent = false
        val provider = PublicMusicInfo(client) { consent }
        val page = InfoEntry("artist:mb:$artist","Hidden artist")
        assertTrue(runCatching { provider.details(page) }.exceptionOrNull() is CancellationException)
        assertTrue(calls.isEmpty())
        consent = true
        val hits = provider.search(ARTIST,"Opened artist","Hidden album")
        assertEquals(listOf("artist:mb:$artist","artist:apple:US:41"), hits.rows.map { it.uid })
        assertFalse(hits.partial)
        assertEquals(setOf("musicbrainz.org","itunes.apple.com"),calls.map { it.url.host }.toSet())
        for (call in calls) {
            assertTrue(call.isHttps)
            assertNull(call.header("Authorization"))
            assertNull(call.header("Cookie"))
            assertFalse(call.url.toString().contains("Hidden"))
            assertNull(call.body)
        }
        consent = false
        assertTrue(runCatching { provider.details(hits.rows.last()) }.exceptionOrNull() is CancellationException)
        assertEquals(2,calls.size)
    }

    @Test fun identifiersAreScopedAndNeverGuessedFromATitle() {
        val local = Track("local", "content://test", title = "Song", artist = "A", album = "B")
        val english = taggedIdentity(local, ARTIST, listOf(artist), group,edition)
        val japanese = taggedIdentity(local.copy(id = "local2",artist = "あ"),ARTIST,listOf(artist),group,edition)
        assertEquals("artist:mb:$artist",english?.second?.uid)
        assertEquals(english?.first?.uid,japanese?.first?.uid)
        assertNull(taggedIdentity(local,ARTIST,listOf(artist,group),group,edition))
        assertNull(taggedIdentity(local,ARTIST,listOf("A"),group,edition))
        val album = taggedIdentity(local,ALBUM,listOf(artist),group,edition)
        assertEquals("album:mb:$group",album?.second?.uid)
        assertEquals(edition,album?.second?.edition)
        assertEquals("https://musicbrainz.org/release-group/$group",album?.first?.sourceUrl())
        val specific = taggedIdentity(local,ALBUM,emptyList(),"",edition)
        assertEquals("album:release:$edition",specific?.second?.uid)
        assertEquals("https://musicbrainz.org/release/$edition",specific?.first?.sourceUrl())
        assertNotEquals(album?.first?.uid,specific?.first?.uid)
        assertEquals("",InfoEntry("artist:mb:../../evil","name").sourceUrl())
        assertEquals("https://music.apple.com/jp/artist/42",InfoEntry("artist:apple:JP:42","name").sourceUrl())
    }

    @Test fun multilingualAliasIsOnlyAReviewSuggestion() {
        val key = "artist:mb:$artist"
        val profiles = mapOf(key to InfoEntity(key,ARTIST,"Artist","artist\nother spelling"))
        val groups = listOf(LibraryGroup(key,"Artist",1,"first"),LibraryGroup("other","Other.Spelling",1,"second"),
            LibraryGroup("different","B",1,"third"))
        assertEquals(setOf(key,"other"),infoSuggestions(groups,profiles))
        assertTrue(infoSuggestions(groups,profiles,setOf("other")).isEmpty())
        val search = Json.parseToJsonElement("""{"artists":[{"id":"$artist","name":"Same","disambiguation":"vocalist",
            "aliases":[{"name":"Other Spelling"}]},{"id":"$group","name":"Same","disambiguation":"composer"}]}""").jsonObject
        val choices = musicSearchRows(search,ARTIST)
        assertEquals(2,choices.size)
        assertNotEquals(choices[0].uid, choices[1].uid)
        assertEquals(listOf("Other Spelling"),choices[0].aliases)
    }

    @Test fun discographyPreservesReissuesAndCollaborationsWhileDeduplicatingRegions() {
        fun release(date: String, credit: String) = Json.parseToJsonElement("""{
            "id":"$edition","date":"$date","title":"Alpha",
            "release-group":{"id":"$group","primary-type":"Single","first-release-date":"2024-04-01"},
            "artist-credit":[{"name":"A","joinphrase":" & ","artist":{"id":"$credit"}},
                {"name":"B","artist":{"id":"$group"}}]
        }""").jsonObject
        val records = musicReleases(listOf(release("2024-04-01",artist),release("2024-04-02",artist),
            release("2026-01-01",artist),release("2026-04-03",group)),artist)
        assertEquals(listOf("2026-01-01","2024-04-02"),records.map { it.date })
        assertTrue(records.first().reissue)
        assertTrue(records.first().collaboration)
        assertEquals("A & B",records.first().artist)
        assertFalse(records.last().reissue)
        // Release search currently omits first-release-date. Join the authoritative release-group browse result.
        val actual = Json.parseToJsonElement("""{"id":"$edition","date":"2023-10-20","title":"A Head Full of Dreams",
            "release-group":{"id":"$group","primary-type":"Album"},"artist-credit":[{"name":"Coldplay","artist":{"id":"$artist"}}]}""").jsonObject
        assertFalse(musicReleases(listOf(actual),artist).single().reissue)
        assertTrue(musicReleases(listOf(actual),artist,mapOf(group to "2015-12-04")).single().reissue)
        val album = Json.parseToJsonElement("""{"media":[{"tracks":[{"number":"1","title":"One"}]},
            {"tracks":[{"number":"A","recording":{"title":"Two"}}]}]}""").jsonObject
        assertEquals(listOf("1.1  One","2.A  Two"),albumTracks(album))
    }

    @Test fun importedDecisionsCannotInjectIdsOrGrantNetworkAccess() {
        val uid = "artist:mb:$artist"
        val saved = InfoEntity(uid,ARTIST,"A","a")
        val fingerprint = InfoSignature("track","title","A","B",45).signature()
        val link = InfoLink("pending:$fingerprint:" + hashInfo("track"),ARTIST,uid,true)
        InfoBackup(listOf(saved),listOf(link)).validate()
        for (bad in listOf(link.copy(manual=false),link.copy(kind=ALBUM),link.copy(excluded="https://invalid"),
            link.copy(trackId="content://private/path"),link.copy(edition="bad"),
            link.copy(edition=edition),link.copy(excluded="album:mb:$group"),link.copy(excluded=uid))) {
            assertThrows(IllegalArgumentException::class.java) { InfoBackup(listOf(saved),listOf(bad)).validate() }
        }
        assertThrows(IllegalArgumentException::class.java) { InfoBackup(listOf(saved),listOf(link,link)).validate() }
        assertEquals(fingerprint,InfoSignature("new-id","title","A","B",45).signature())
    }
}
