package app.semplice.player

import app.semplice.player.info.*
import app.semplice.player.library.Track
import org.junit.Assert.*
import org.junit.Test

class MusicInfoTest {
    private val artist = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    private val group = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    private val edition = "cccccccc-cccc-cccc-cccc-cccccccccccc"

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
