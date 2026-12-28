package app.semplice.player

import app.semplice.player.library.externalParentId
import app.semplice.player.library.externalStorageId
import app.semplice.player.library.externalTreeChildId
import app.semplice.player.library.mediaParentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongLocationTest {
    @Test fun onlyExternalStorageDocumentsHavePathStyleParents() {
        assertEquals("primary:Music/夏 天", externalParentId("primary:Music/夏 天/03.mp3"))
        assertEquals("F34D-1234:", externalParentId("F34D-1234:album.flac"))
        for (id in listOf("root", ":invalid.mp3", "primary:", "primary:../other/file", "primary:folder//a")) {
            assertNull(externalParentId(id))
        }
    }

    @Test fun documentsShortcutUsesTheGrantedNamespaceInBothDirections() {
        val path = "音乐/A.mp3"
        assertEquals("primary:Documents", externalStorageId("home:"))
        assertEquals("home:$path", externalTreeChildId("home:", "primary:Documents/$path"))
        assertEquals("home:$path", externalTreeChildId("home:音乐", "primary:Documents/$path"))
        assertEquals("primary:Documents/$path", externalTreeChildId("primary:", "home:$path"))
        assertEquals("primary:Documents/$path", externalTreeChildId("primary:Documents/音乐", "home:$path"))
        assertEquals("F34D-1234:$path", externalTreeChildId("F34D-1234:", "F34D-1234:$path"))
    }

    @Test fun shortcutDoesNotAdmitOtherVolumesSimilarFoldersOrInvalidPaths() {
        for (child in listOf("home:Music", "home:music/song.mp3", "primary:Documents/Music2/song.mp3",
            "F34D-1234:Documents/Music/song.mp3", "home:Music/../song.mp3", "home:Music/./song.mp3",
            "home:Music//song.mp3", "home:Music/\u0000song.mp3", "home:Music/..\\song.mp3",
            "home:Music/", "home:/Music/song.mp3", "primary:Download/Music/song.mp3")) {
            assertNull(child, externalTreeChildId("home:Music", child))
        }
        assertNull(externalTreeChildId("primary:Documents", "home:"))
        assertNull(externalTreeChildId("home:..", "primary:Documents/song.mp3"))
        assertNull(externalTreeChildId("home", "home:Music/song.mp3"))
    }

    @Test fun localDownloadsAndMountedCardsKeepTheirOwnVolumes() {
        assertEquals("primary:Music/Semplice", mediaParentId("external_primary", "Music/Semplice/", emptyList()))
        assertEquals("F34D-1234:Albums", mediaParentId("f34d-1234", "Albums/", listOf("F34D-1234")))
        assertNull(mediaParentId("external", "Music/", emptyList()))
        assertNull(mediaParentId("external_primary", "Music/../Private", emptyList()))
        assertNull(mediaParentId("external_primary", null, emptyList()))
    }
}
