package app.semplice.player

import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.AiTask
import app.semplice.player.ai.MetadataLookupSkill
import app.semplice.player.ai.MusicCandidate
import app.semplice.player.ai.MusicLookup
import app.semplice.player.ai.formattedLyrics
import app.semplice.player.ai.transcriptionAudioExtension
import app.semplice.player.ai.transcriptionLyrics
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.decodeLyricDraft
import app.semplice.player.playback.encodeLyricDraft
import app.semplice.player.playback.validLyricDraft
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAiLyricsTest {
    @Test fun manualDraftRoundTripsTimedAndUntimedLinesAndFindsLastCue() {
        val lines = listOf(LyricLine(null, "未标记"), LyricLine(120, "First"), LyricLine(null, ""),
            LyricLine(1_540, "Last"), LyricLine(1_540, "重复"))
        val encoded = encodeLyricDraft(lines)
        assertEquals(lines, decodeLyricDraft(encoded.decodeToString()))
        val sheet = LyricSheet(lines)
        assertEquals(-1, sheet.activeAt(0))
        assertEquals(1, sheet.activeAt(1_500))
        assertEquals(4, sheet.activeAt(1_540))
        assertEquals(1, sheet.activeAt(200))
        assertFalse(validLyricDraft(lines.reversed()))
        assertThrows(IOException::class.java) { encodeLyricDraft(lines.reversed()) }
    }

    @Test fun lyricFormattingNeverReplacesContentOrInventsTimeCues() {
        val timed = listOf(LyricLine(320, "la  la!"), LyricLine(null, "我 们"))
        assertEquals(listOf(LyricLine(320, "la la!"), LyricLine(null, "我们")),
            formattedLyrics(timed, """["la la!", "我们"]"""))
        assertEquals(AiIssue.PROTOCOL, assertThrows(AiFailure::class.java) {
            formattedLyrics(timed, """["la la! 我们"]""")
        }.issue)
        assertThrows(AiFailure::class.java) { formattedLyrics(timed, """["la la.","我们"]""") }
        val plain = listOf(LyricLine(null, "One two."))
        assertEquals(listOf(LyricLine(null, "One"), LyricLine(null, "two.")),
            formattedLyrics(plain, """["One","two."]"""))
        assertThrows(AiFailure::class.java) { formattedLyrics(plain, """["two.","One"]""") }
    }

    @Test fun nativeTranscriptionResponseIsEditableAndNeverParsedAsLrc() {
        assertEquals("mp3", transcriptionAudioExtension("audio/mpeg", null))
        assertEquals("m4a", transcriptionAudioExtension(null, "Song.M4A"))
        assertEquals("flac", transcriptionAudioExtension("audio/flac", "file.flac"))
        assertNull(transcriptionAudioExtension("audio/x-ms-wma", "file.wma"))
        assertEquals(listOf(LyricLine(null, "[00:13]first"), LyricLine(null, "又一句")),
            transcriptionLyrics("""{"text":"[00:13]first\n又一句"}"""))
        assertThrows(AiFailure::class.java) { transcriptionLyrics("""{"text":" "}""") }
        assertThrows(AiFailure::class.java) { transcriptionLyrics("""{"text":42}""") }
    }

    @Test fun metadataSkillChoosesKnownEvidenceAndRetainsFieldsTheCatalogDidNotFind() = runTest {
        val track = Track("private-id", "content://local/private", title = "name", artist = "Existing",
            album = "Local album", durationMs = 80_000L)
        val tags = TrackTags("Title", "", "")
        val candidate = MusicCandidate(tags, 80_000, "https://musicbrainz.org/recording/verified",
            AiChange.Metadata(tags, 2001, 7), version = "studio")
        val lookup = object : MusicLookup {
            override suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate> {
                assertEquals(AiTask.METADATA, task)
                return listOf(candidate)
            }
            override suspend fun cover(release: String) = error("No cover expected")
        }
        val result = MetadataLookupSkill.run(track, lookup) { system, prompt ->
            assertTrue(system.contains("exact recording"))
            assertTrue(prompt.contains("studio"))
            assertFalse(prompt.contains(track.uri) || prompt.contains(track.id) || prompt.contains(candidate.source))
            "C1"
        }
        assertEquals(AiChange.Metadata(TrackTags("Title", "Existing", "Local album"), 2001, 7), result?.change)
        assertNull(MetadataLookupSkill.run(track, lookup) { _, _ -> "NONE" })
        assertEquals(AiIssue.PROTOCOL, (runCatching {
            MetadataLookupSkill.run(track, lookup) { _, _ -> "C2" }
        }.exceptionOrNull() as AiFailure).issue)
    }
}
