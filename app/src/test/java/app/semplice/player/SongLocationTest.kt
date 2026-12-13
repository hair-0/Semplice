package app.semplice.player

import app.semplice.player.library.externalParentId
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

    @Test fun localDownloadsAndMountedCardsKeepTheirOwnVolumes() {
        assertEquals("primary:Music/Semplice", mediaParentId("external_primary", "Music/Semplice/", emptyList()))
        assertEquals("F34D-1234:Albums", mediaParentId("f34d-1234", "Albums/", listOf("F34D-1234")))
        assertNull(mediaParentId("external", "Music/", emptyList()))
        assertNull(mediaParentId("external_primary", "Music/../Private", emptyList()))
        assertNull(mediaParentId("external_primary", null, emptyList()))
    }
}
