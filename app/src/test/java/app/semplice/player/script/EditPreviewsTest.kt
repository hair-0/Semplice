package app.semplice.player.script

import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.data.RecordingDetails
import app.semplice.player.library.EmbeddedMetadata
import app.semplice.player.library.MetadataOverride
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.LyricBaseline
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricWord
import app.semplice.player.playback.VocalLayer
import app.semplice.player.playback.Vocals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class EditPreviewsTest {
    private val song = Track("local", "content://qa/id", title = "Before")
    private val recording = RecordingDetails(song.id, 1988, 3, "local")
    private val preview = EditPreview(song, recording)
    private val baseline = LyricBaseline(listOf(LyricLine(50L, "fixture", "translation")), "sidecar")

    private fun changed(action: () -> Unit) {
        assertEquals(AiIssue.CHANGED, assertThrows(AiFailure::class.java) { action() }.issue)
    }

    @Test fun appOnlyTagsArePendingEvenWhenTheCandidateStillMatchesRoom() {
        val file = EmbeddedMetadata(mapOf("TITLE" to listOf("Before"), "ARTIST" to listOf("A", "B"),
            "DATE" to listOf("1988-04-11"), "TRACKNUMBER" to listOf("03/14")))
        val local = MetadataOverride(song.id, "Changed", "A; B", "Unsaved", "Before", "A", "", false)
        val displayed = TrackTags("Changed", "A; B", "Unsaved")
        assertEquals(listOf("title", "album"), pendingTagNames(displayed, local, recording, file))
        val request = buildJsonObject { put("title", "Changed"); put("artist", "A; B") }
        assertEquals(setOf("TITLE"), proposedFileFields(displayed, displayed, local, file, request))
        assertEquals(setOf("TITLE"), proposedFileFields(displayed, displayed.copy(title = "Review"), local, file, request))
        assertEquals(emptySet<String>(), proposedFileFields(displayed, displayed, null, file, request))
        assertEquals(listOf("year", "trackNumber"), pendingTagNames(displayed, null,
            recording.copy(releaseYear = 2025, trackNumber = 1), file))
        assertEquals(1988, file.year())
        assertEquals(3, file.number())
    }

    @Test fun browsingOtherPagesCannotSubstituteTheSongOrRecordingBehindAnEarlierChoice() {
        val cache = EditPreviews()
        val original = cache.remember(preview)
        repeat(1024) { cache.observe(song.copy(id = "$it")) }
        val later = song.copy(title = "After")
        cache.observe(later)
        assertEquals(later, cache.observed(song.id))
        val reviewed = requireNotNull(cache.find(original, song.id))
        reviewed.check(song.copy(titleSort = "reindexed"), recording)
        changed { reviewed.check(later, recording) }
        changed { reviewed.check(song.copy(uri = "content://qa/new"), recording) }
        changed { reviewed.check(song, recording.copy(releaseYear = 1999)) }
        changed { reviewed.check(song, null) }
        changed { cache.find(original, "different") }
        changed { EditPreviews().find(original, song.id) }
        assertNull(cache.find("", song.id))
    }

    @Test fun aConsumedOrExpiredPreviewCannotBeSilentlyRecreated() {
        val cache = EditPreviews()
        val first = cache.remember(preview)
        val second = cache.remember(preview)
        val other = cache.remember(preview.copy(track = song.copy(id = "other")))
        cache.committed(song.id)
        changed { cache.find(first, song.id) }
        changed { cache.find(second, song.id) }
        assertNotNull(cache.find(other, "other"))
        repeat(65) { cache.remember(preview) }
        changed { cache.find(other, "other") }
    }

    @Test fun lyricChecksIncludeTimeTranslationAndSidecarEvenOnLongLists() {
        val cache = EditPreviews()
        repeat(1000) { cache.observe("$it", baseline) }
        cache.observe(song.id, baseline)
        val proof = requireNotNull(cache.observedLyrics(song.id))
        proof.check(baseline.copy())
        changed { proof.check(baseline.copy(sidecar = null)) }
        changed { proof.check(baseline.copy(lines = listOf(baseline.lines[0].copy(timeMs = 66L)))) }
        changed { proof.check(baseline.copy(lines = listOf(baseline.lines[0].copy(translation = null)))) }
        changed { proof.check(baseline.copy(lines = emptyList())) }
        cache.committed(song.id)
        assertNull(cache.observedLyrics(song.id))
    }

    @Test fun translationsPreserveOriginalLayersAndRefusePartialOrMalformedRows() {
        val vocals = Vocals(roman = VocalLayer("roman"), backing = VocalLayer("back"), translated = VocalLayer("prior"))
        val originals = listOf(
            LyricLine(20, "first", "prior", listOf(LyricWord(20, 200, 0, 5)), 250, vocals),
            LyricLine(null, "second")
        )
        val rows = translatedDraft(originals, JsonArray(listOf(JsonPrimitive("una"), JsonPrimitive("dos"))))
        assertEquals(originals[0].copy(translation = "una", vocals = vocals.copy(translated = null)), rows[0])
        assertEquals(originals[1].copy(translation = "dos"), rows[1])
        assertThrows(IllegalArgumentException::class.java) { translatedDraft(originals, JsonArray(emptyList())) }
        for (invalid in listOf(JsonPrimitive("a\nb"), JsonPrimitive(5), JsonPrimitive(" "), JsonPrimitive("x".repeat(4001)))) {
            assertThrows(IllegalArgumentException::class.java) {
                translatedDraft(originals, JsonArray(listOf(JsonPrimitive("ok"), invalid)))
            }
        }
    }

    @Test fun onlyChosenTextIsWrittenAndUnrelatedLongValuesAreNeverTruncated() {
        val old = TrackTags("A".repeat(360), "artist", "album")
        val noTags = proposedTags(old, buildJsonObject { put("year", 2020); put("artist", "   ") })
        assertEquals(old, noTags)
        assertEquals(emptySet<String>(), changedTextFields(old, noTags))
        val album = proposedTags(old, buildJsonObject { put("album", "  New  "); put("artist", "artist") })
        assertEquals(old.copy(album = "New"), album)
        assertEquals(setOf("ALBUM"), changedTextFields(old, album))
    }
}
