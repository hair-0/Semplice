package app.semplice.player

import app.semplice.player.ai.*
import app.semplice.player.design.playbackFraction
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.LyricLine
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class WorkflowDraftTest {
    private val tags = TrackTags("Orbit", "Original artist", "")
    private val before = WorkflowSnapshot(tags, "content://test/song", 7000, "stamp", emptyList(), false, null, null, false, null)
    private val lines = listOf(LyricLine(1500, "A line"))

    @Test fun declineAnArtistCorrectionAlsoDisablesItsLyricsCoverAndTranslation() {
        val newTags = tags.copy(artist = "Correct artist")
        val d = SongDraft(before, tags = newTags, lines = lines, lyricIdentity = newTags,
            cover = "release", coverIdentity = newTags, language = WorkflowLanguage.JAPANESE,
            translated = listOf("軌道", "一行"), translationTitle = newTags.title, translationLines = lines)
        assertEquals(d.fields(), d.compatible(d.fields()))
        assertTrue(d.compatible(d.fields() - DraftField.ARTIST).isEmpty())
        assertEquals(setOf(DraftField.ARTIST, DraftField.COVER), d.compatible(d.fields() - DraftField.LYRICS))
    }

    @Test fun lyricsRetrievedBeforeAnIndependentMetadataCorrectionRemainSelectable() {
        val d = SongDraft(before, tags = tags.copy(album = "Album"), lines = lines, lyricIdentity = tags)
        assertEquals(setOf(DraftField.LYRICS), d.compatible(setOf(DraftField.LYRICS)))
        val prefs = WorkflowPreferences(recipes = listOf(WorkflowRecipe("1", "My order",
            listOf(WorkflowStep.SEARCH, WorkflowStep.LANGUAGE, WorkflowStep.METADATA))))
        assertEquals(prefs, Json.decodeFromString<WorkflowPreferences>(Json.encodeToString(prefs)))
    }

    @Test fun pillProgressIsBoundedEvenWhenDurationIsUnknownOrPlaybackSeeks() {
        assertEquals(0f, playbackFraction(3, 0))
        assertEquals(0f, playbackFraction(-1, 100))
        assertEquals(.5f, playbackFraction(2500, 5000))
        assertEquals(1f, playbackFraction(7000, 5000))
    }
}
