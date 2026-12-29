package app.semplice.player

import app.semplice.player.data.*
import app.semplice.player.library.Track
import app.semplice.player.library.tags
import app.semplice.player.library.sameContentAs
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.zip.ZipEntry
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveIntegrityTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun derivedIndicesMayChangeDuringReviewButMediaAndTagsMustBeUnchanged() {
        val row = Track("track", "content://folder/file", title = "A")
        assertTrue(row.sameContentAs(row.copy(searchKey = "search", titleSort = "sort", artistSort = "artist")))
        assertFalse(row.sameContentAs(null))
        assertFalse(row.sameContentAs(row.copy(title = "Edited")))
        assertFalse(row.sameContentAs(row.copy(uri = "content://folder/new")))
        assertFalse(row.sameContentAs(row.copy(size = 32)))
        assertFalse(row.sameContentAs(row.copy(available = false)))
    }

    @Test fun playlistsOnlySupplyRelativeNamesForLocalMatching() {
        val entries = parseM3u("\uFEFF#EXTM3U\r\n#EXTINF:123.5,Artist - A\r\nC:\\Music\\track.m4a\n../B.flac\n")
        assertEquals(listOf("track.m4a", "B.flac"), entries.map { it.name })
        assertEquals("A", entries.first().tags.title)
        assertEquals("Artist", entries.first().tags.artist)
        assertEquals(123500L, entries.first().duration)
        val song = Track("a", "content://local", title = "A", artist = "Artist", durationMs = 123000)
        assertTrue(MatchIndex(listOf(song)).match(entries.first()) { error("No fingerprint") }.certain)
        assertFalse(MatchIndex(listOf(song.copy(durationMs = 120000))).match(entries.first()) { null }.certain)
        assertThrows(IllegalArgumentException::class.java) { parseM3u("#EXTM3U\n") }
    }

    @Test fun playlistLinksAndConflictingArtistsNeverAutoSelectTheWrongRecording() {
        val entries = parseM3u("#EXTINF:1,Remote - Stream\nhttps://example.invalid/remote.mp3\n#EXTINF:5,A - Track\n./one.flac")
        assertEquals(1, entries.size)
        assertEquals("one.flac", entries.single().name)
        val other = Track("a", "content://test", title = "Track", artist = "B", durationMs = 5000)
        val match = MatchIndex(listOf(other), mapOf("a" to "one.flac")).match(entries.single()) { null }
        assertFalse(match.certain)
        assertEquals(listOf(other), match.candidates)
    }

    @Test fun boundedInputNeverWritesPastALimitOrSpinsOnZeroLengthReads() {
        val dest = ByteArrayOutputStream()
        assertEquals(3L, byteArrayOf(1,2,3).inputStream().copyChecked(dest,3))
        assertThrows(ArchiveSizeException::class.java) { byteArrayOf(1,2,3).inputStream().copyChecked(dest,2) }
        val broken = object : InputStream() {
            override fun read() = -1
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }
        assertThrows(IOException::class.java) { broken.copyChecked(dest,100) }
        assertEquals(3, dest.size())
    }

    @Test fun archiveWriterEnforcesReaderLimitsBeforePublishing() {
        val dest = ByteArrayOutputStream()
        LibraryZip(dest,temporary.newFolder(),EmptyCoroutineContext).use { zip ->
            zip.putNextEntry(ZipEntry("credit-42.json"))
            zip.write(ByteArray(8192))
            assertThrows(ArchiveSizeException::class.java) { zip.write(42) }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("cover-0.png"))
            zip.write(byteArrayOf(0))
            zip.closeEntry()
        }
    }

    @Test fun largeDuplicateGroupsAreBoundedAndReadEachLocalSampleOnlyOnce() {
        val tracks = List(500) { Track("item-$it","content://local/$it",title="Same",artist="A",size=2000,durationMs=3000) }
        val index = MatchIndex(tracks)
        var reads = 0
        repeat(200) { n ->
            val identity = SongIdentity("old-$n",tracks.first().tags(),3000,"2000:same")
            val choice = index.match(identity) { reads++; "2000:same" }
            assertFalse(choice.certain)
            assertEquals(50, choice.candidates.size)
        }
        assertEquals(500, reads)
    }
}
