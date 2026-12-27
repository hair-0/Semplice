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

    @Test fun queueRemapKeepsDuplicateOccurrencesAndAdjustsTheShuffleRanks() {
        val old = QueueSet("a","Test",2,45,true,1,0)
        val members = listOf("x","y","x","z").mapIndexed { position, id ->
            QueueMember(old.id,position,id,listOf(2,0,1,3)[position])
        }
        val copy = requireNotNull(old.remap(members,mapOf("x" to "new-x","z" to "new-z"),"b"))
        assertEquals(1, copy.queue.current)
        assertEquals(45L, copy.queue.atMs)
        assertEquals(listOf("new-x","new-x","new-z"), copy.members.map { it.mediaId })
        assertEquals(listOf(1,0,2), copy.members.map { it.playOrder })
        assertTrue(copy.members.all { it.owner == "b" })
        assertNull(old.remap(members, emptyMap()))
        assertEquals(0L, old.remap(members,mapOf("y" to "new-y"))?.queue?.atMs)
        assertThrows(IllegalArgumentException::class.java) { old.remap(members.reversed(), emptyMap()) }
    }

    @Test fun namesStayShortAndExistingCollectionsRemainIntact() {
        val used = mutableSetOf("Focus", "Focus (2)")
        assertEquals("Focus (3)", uniqueArchiveName(" Focus ",used))
        val names = List(20) { uniqueArchiveName("a".repeat(130),used,80) }
        assertEquals(20, names.toSet().size)
        assertTrue(names.all { it.length <= 80 })
        val rule = SmartRule("test","Focus")
        assertThrows(IllegalArgumentException::class.java) { validateCollections(listOf(rule,rule),emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { validateCollections(listOf(rule.copy(recentDays = -1)),emptyList()) }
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
