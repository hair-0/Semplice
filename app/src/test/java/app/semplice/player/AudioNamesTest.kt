package app.semplice.player.library

import org.junit.Assert.*
import org.junit.Test

class AudioNamesTest {
    private val draft = TrackTags("冬日", "Studio", "Album")
    private fun name(mode: NamePattern, text: String = "") = audioName("old.MP3", draft, mode, text)

    @Test fun previewCannotReplaceSuffixOrEscapeFolder() {
        assertEquals("冬日.MP3", name(NamePattern.TITLE))
        assertEquals("冬日 - Studio.MP3", name(NamePattern.TITLE_ARTIST))
        assertEquals("Studio - 冬日.MP3", name(NamePattern.ARTIST_TITLE))
        assertEquals("_a_b_c.MP3", name(NamePattern.CUSTOM, "../a:b\\c.mp3"))
        assertEquals("a.wav.MP3", name(NamePattern.CUSTOM, "a.wav"))
        assertNull(name(NamePattern.CUSTOM, " .. "))
        assertNull(audioName("opaque", draft, NamePattern.TITLE, ""))
        assertEquals("winter.live.lrc", "winter.live.MP3".lrcName())
    }

    @Test fun limitByBytesWithoutSplittingSurrogatePairs() {
        val long = "乐".repeat(79) + "🎧".repeat(50)
        val target = requireNotNull(name(NamePattern.CUSTOM, long))
        assertEquals("乐".repeat(79) + ".MP3", target)
        assertTrue(target.toByteArray().size <= 255)
        assertEquals("é.MP3", name(NamePattern.CUSTOM, "e\u0301"))
    }

    @Test fun pendingLocalChangesSurviveReopeningEditorButNotScannerFallbacks() {
        val local = MetadataOverride("id", draft.title, draft.artist, null, "旧标题", draft.artist, draft.album, false)
        assertEquals(setOf("TITLE"), pendingFields(draft, draft, local))
        assertEquals(setOf("TITLE", "ALBUM"), pendingFields(draft.copy(album = ""), draft, local))
        assertTrue(pendingFields(draft, draft, null).isEmpty())
    }

    @Test fun noOpDoesNotCollapseMultipleArtistsOrTouchUnapprovedFields() {
        val embedded = EmbeddedMetadata(mapOf("ARTIST" to listOf("Studio", "Guest"), "TITLE" to listOf("冬日")))
        assertTrue(embedded.differs(draft, setOf("ARTIST", "TITLE")).isEmpty())
        assertEquals(setOf("ALBUM"), embedded.differs(draft.copy(artist = "Studio; Guest"), draft.fields().keys))
        assertTrue(embedded.differs(draft.copy(artist = "Other"), setOf("TITLE")).isEmpty())
    }
}
