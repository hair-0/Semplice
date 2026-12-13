package app.semplice.player.ai

import app.semplice.player.library.TrackTags
import app.semplice.player.playback.*
import kotlinx.serialization.Serializable

internal data class MatchedLyrics(val lines: List<LyricLine>, val verified: Boolean)

internal enum class WorkflowStep { METADATA, SEARCH, TRANSCRIBE, FORMAT, ALIGN, LANGUAGE, COVER, ONLINE_LYRICS }
internal enum class WorkflowLanguage(val mode: SongTextMode) {
    SIMPLIFIED(SongTextMode(form = ChineseForm.SIMPLIFIED)), TRADITIONAL(SongTextMode(form = ChineseForm.TRADITIONAL)),
    CHINESE(SongTextMode(TextLanguage.CHINESE)), JAPANESE(SongTextMode(TextLanguage.JAPANESE)),
    ENGLISH(SongTextMode(TextLanguage.ENGLISH)), KOREAN(SongTextMode(TextLanguage.KOREAN)),
    BILINGUAL(SongTextMode(bilingual = true));
    val target get() = if (mode.bilingual) TextLanguage.CHINESE else mode.language
}

@Serializable internal data class WorkflowRecipe(
    val id: String, val name: String, val steps: List<WorkflowStep> = listOf(WorkflowStep.METADATA, WorkflowStep.SEARCH, WorkflowStep.COVER),
    val manual: Boolean = true, val language: WorkflowLanguage = WorkflowLanguage.SIMPLIFIED,
    val speechDestination: String? = null,
    val translationDestination: String? = null,
    val promptSnapshot: Map<String, String>? = null,
    val runId: String? = null,
    val assistant: Boolean = false,
) {
    fun available(ai: Boolean, online: Boolean) = steps.isNotEmpty() && steps.all {
        when (it) {
            WorkflowStep.ONLINE_LYRICS -> online
            WorkflowStep.LANGUAGE -> language.target == TextLanguage.ORIGINAL || ai || (online && language.target == TextLanguage.CHINESE)
            else -> ai
        }
    }
    val needsTranslation get() = WorkflowStep.LANGUAGE in steps && language.target != TextLanguage.ORIGINAL
    val needsAudio get() = WorkflowStep.TRANSCRIBE in steps || WorkflowStep.ALIGN in steps
}

@Serializable internal data class WorkflowPreferences(
    val mode: String = "METADATA", val modeOrder: List<String> = emptyList(),
    val recipes: List<WorkflowRecipe> = emptyList(), val lastRecipe: String? = null,
)

internal enum class DraftField { TITLE, ARTIST, ALBUM, YEAR, NUMBER, LYRICS, COVER, LANGUAGE }
@Serializable internal data class WorkflowSnapshot(
    val tags: TrackTags, val uri: String, val duration: Long, val fileStamp: String,
    val lines: List<LyricLine>, val cover: Boolean, val year: Int?, val number: Int?,
    val protectedTags: Boolean, val languageMode: SongTextMode?, val sidecarStamp: String? = null,
)
@Serializable internal data class SongDraft(
    val before: WorkflowSnapshot, val tags: TrackTags = before.tags,
    val year: Int? = before.year, val number: Int? = before.number, val source: String = "",
    val lines: List<LyricLine> = before.lines, val lyricIdentity: TrackTags? = null,
    val cover: String? = null, val coverSource: String = "", val coverIdentity: TrackTags? = null,
    val heard: List<LyricLine>? = null, val translated: List<String>? = null,
    val language: WorkflowLanguage? = null, val translationTitle: String? = null,
    val translationLines: List<LyricLine>? = null,
    val pendingTranslations: List<String>? = null, val translationOrigin: String? = null,
    val expected: WorkflowSnapshot? = null, val approved: Set<DraftField>? = null, val localOnly: Boolean = false,
    val needsReview: Boolean = false, val notes: Set<WorkflowStep> = emptySet(),
) {
    fun fields(): Set<DraftField> = buildSet {
        if (tags.title != before.tags.title) add(DraftField.TITLE)
        if (tags.artist != before.tags.artist) add(DraftField.ARTIST)
        if (tags.album != before.tags.album) add(DraftField.ALBUM)
        if (year != before.year) add(DraftField.YEAR)
        if (number != before.number) add(DraftField.NUMBER)
        if (lines != before.lines) add(DraftField.LYRICS)
        if (cover != null) add(DraftField.COVER)
        if (language != null) add(DraftField.LANGUAGE)
    }

    fun acceptedTags(fields: Set<DraftField>) = TrackTags(
        if (DraftField.TITLE in fields) tags.title else before.tags.title,
        if (DraftField.ARTIST in fields) tags.artist else before.tags.artist,
        if (DraftField.ALBUM in fields) tags.album else before.tags.album,
    )

    // A lookup depends on edits already staged when it ran, never on future steps.
    fun compatible(fields: Set<DraftField>): Set<DraftField> {
        val result = fields.toMutableSet()
        val accepted = acceptedTags(fields)
        fun valid(identity: TrackTags?): Boolean = identity == null ||
            ((identity.title == before.tags.title || identity.title == accepted.title) &&
             (identity.artist == before.tags.artist || identity.artist == accepted.artist) &&
             (identity.album == before.tags.album || identity.album == accepted.album))
        if (!valid(lyricIdentity)) result.remove(DraftField.LYRICS)
        if (!valid(coverIdentity)) result.remove(DraftField.COVER)
        val finalLines = if (DraftField.LYRICS in result) lines else before.lines
        if (translated != null && (translationTitle != accepted.title || translationLines != finalLines))
            result.remove(DraftField.LANGUAGE)
        return result
    }
}
