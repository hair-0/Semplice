package app.semplice.player

import app.semplice.player.ai.AiPlaylistAdvisor
import app.semplice.player.ai.AiPlaylistResult
import app.semplice.player.ai.TrackSummary
import app.semplice.player.ai.UnavailableAiPlaylistAdvisor
import app.semplice.player.downloads.audioFilename
import app.semplice.player.downloads.downloadWorkName
import app.semplice.player.playback.PlaybackSnapshot
import app.semplice.player.playback.RestorePlan
import app.semplice.player.playback.restoreQueue
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalStateTest {
    @Test fun resumeKeepsTheCurrentOccurrenceOfRepeatedTracks() {
        val snapshot = PlaybackSnapshot(listOf("missing", "violin", "piano", "violin"), 3, 31_500, true, 2)
        assertEquals(RestorePlan(listOf("violin", "piano", "violin"), 2, 31_500),
            restoreQueue(snapshot, setOf("violin", "piano")))
    }

    @Test fun resumeSkipsRemovedTracksAndDoesNotReuseTheirProgress() {
        val snapshot = PlaybackSnapshot(listOf("a", "b", "c"), 1, 20_000, false, 0)
        assertEquals(RestorePlan(listOf("a", "c"), 1, 0), restoreQueue(snapshot, setOf("a", "c")))
        assertEquals(RestorePlan(listOf("a"), 0, 0), restoreQueue(snapshot, setOf("a")))
        assertNull(restoreQueue(snapshot, emptySet()))
    }

    @Test fun downloadFilenameHasNoDirectoriesAndDoesNotSplitSurrogatePairs() {
        assertEquals("_a_b_piano.wav", audioFilename("../a/b:piano", "wav"))
        assertEquals("Audio.flac", audioFilename("...", "flac"))
        val short = audioFilename("x".repeat(71) + "🎵", "mp3")
        assertTrue(short.endsWith(".mp3"))
        assertEquals(71, short.substringBeforeLast('.').length)
        assertNotEquals(downloadWorkName("first", "same"), downloadWorkName("second", "same"))
    }

    @Test fun theAiExtensionIsUnavailableAndCanBeReplacedByATestDouble() = runTest {
        val tracks = listOf(TrackSummary("local-1", "Piece", "Artist", "Album"))
        assertEquals(AiPlaylistResult.Unavailable, UnavailableAiPlaylistAdvisor.suggestPlaylist("Focus", tracks))
        val fake = AiPlaylistAdvisor { _, candidates -> AiPlaylistResult.Suggestions(candidates.map { it.id }) }
        assertEquals(AiPlaylistResult.Suggestions(listOf("local-1")), fake.suggestPlaylist("Focus", tracks))
    }
}
