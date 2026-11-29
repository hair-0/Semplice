package app.semplice.player

import app.semplice.player.library.searchPattern
import app.semplice.player.sources.AudioType
import app.semplice.player.sources.ManifestError
import app.semplice.player.sources.SourceFormatException
import app.semplice.player.sources.SourceManifest
import app.semplice.player.sources.SourceManifestParser
import app.semplice.player.sources.SourceTrack
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceManifestTest {
    private val track = SourceTrack("aria-demo", " Aria ", "https://music.example/aria.wav", "audio/x-wav", " ")
    private val valid = SourceManifest(1, "example-label", " Demo ", listOf(track))

    private fun parse(manifest: SourceManifest) = SourceManifestParser.parse(Json.encodeToString(manifest))
    private fun rejects(error: ManifestError, manifest: SourceManifest) {
        assertEquals(error, assertThrows(SourceFormatException::class.java) { parse(manifest) }.error)
    }

    @Test fun normalizesImportedMetadataAndAudioType() {
        val manifest = parse(valid)
        assertEquals("Demo", manifest.name)
        assertEquals(track.copy(title = "Aria", mimeType = "audio/wav", artist = null), manifest.tracks.single())
        assertTrue(AudioType.WAV.matchesResponse("Audio/X-Wav; charset=UTF-8"))
        assertTrue(AudioType.WAV.matchesResponse("application/octet-stream"))
        assertFalse(AudioType.WAV.matchesResponse("text/html"))
        assertFalse(AudioType.WAV.matchesResponse("audio/mpeg"))
    }

    @Test fun rejectsUnsupportedManifestVersionsAndBadIds() {
        rejects(ManifestError.VERSION, valid.copy(schemaVersion = 2))
        rejects(ManifestError.SOURCE, valid.copy(id = "../sample"))
        rejects(ManifestError.TRACK, valid.copy(tracks = listOf(track.copy(id = "track:name"))))
    }

    @Test fun rejectsDuplicateTrackIdsAndNonAudio() {
        rejects(ManifestError.DUPLICATE, valid.copy(tracks = listOf(track, track)))
        rejects(ManifestError.AUDIO_TYPE, valid.copy(tracks = listOf(track.copy(mimeType = "text/html"))))
    }

    @Test fun rejectsUnsafeOrIncompleteLocations() {
        listOf("http://music.example/a", "https:/a", "file:///sdcard/a", "https://alice@music.example/a",
            "https://music.example:69999/a", "https://music.example/a#fragment").forEach { url ->
            rejects(ManifestError.URL, valid.copy(tracks = listOf(track.copy(downloadUrl = url))))
        }
    }

    @Test fun rejectsMalformedAndOversizedInput() {
        assertEquals(ManifestError.INVALID_JSON, assertThrows(SourceFormatException::class.java) {
            SourceManifestParser.parse("{")
        }.error)
        assertEquals(ManifestError.TOO_LARGE, assertThrows(SourceFormatException::class.java) {
            SourceManifestParser.parse(" ".repeat(SourceManifestParser.MAX_BYTES + 1))
        }.error)
    }

    @Test fun searchTreatsWildcardCharactersAsLiteral() {
        assertEquals("%50\\%\\_\\\\音乐%", searchPattern("  50%_\\音乐  "))
        assertEquals("", searchPattern(" "))
    }
}
