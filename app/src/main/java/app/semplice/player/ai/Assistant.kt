package app.semplice.player.ai

import android.app.Application
import androidx.room.withTransaction
import app.semplice.player.MainViewModel
import app.semplice.player.library.*
import app.semplice.player.playback.TextLanguage
import app.semplice.player.playback.sourceLyricsTag
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID

internal const val REQUEST_CONTRACT = """Return only a JSON object with these fields, omitting defaults.
action: LOOKUP | PLAYLIST | WORKFLOW. query: literal artist, title or album substring (optional).
favorites: boolean, language: song language code like ja or en (optional).
missing: COVER | METADATA | LYRICS | CHINESE. Only use for missing items (optional).
For songs missing Chinese translations set missing to CHINESE. Never use it for general language changes.
recentDays: 1 to 365 ranked by local listening time, limit: 1 to 5000 (optional).
playlist: 1-80 character name for a NEW ordinary playlist.
steps: array of METADATA, SEARCH, FORMAT, LANGUAGE, COVER, ONLINE_LYRICS (only for WORKFLOW).
target: BILINGUAL for adding Chinese translations, or SIMPLIFIED, TRADITIONAL, CHINESE, JAPANESE, ENGLISH, KOREAN.
For missing Chinese translations choose LANGUAGE and BILINGUAL. Never include tools, commands or deletion.
For unsupported requests return {}."""

@Serializable internal data class AssistantPlan(
    val action: String, val query: String = "", val favorites: Boolean = false,
    val language: String? = null, val recentDays: Int? = null, val limit: Int = 5000, val missing: String? = null,
    val playlist: String? = null, val steps: List<WorkflowStep> = emptyList(),
    val target: WorkflowLanguage = WorkflowLanguage.BILINGUAL
) {
    fun validate() {
        require(action in setOf("LOOKUP", "PLAYLIST", "WORKFLOW"))
        require(query.length <= 200 && query.none(Char::isISOControl))
        require(language == null || language.matches(Regex("[a-z]{2,3}")))
        require(missing == null || missing in setOf("COVER", "METADATA", "LYRICS", "CHINESE"))
        require(recentDays == null || recentDays in 1..365)
        require(limit in 1..5000)
        require((action == "PLAYLIST") == (playlist != null))
        if (playlist != null) require(playlist.isNotBlank() && playlist.length <= 80 && playlist.none(Char::isISOControl))
        require((action == "WORKFLOW") == steps.isNotEmpty())
        require(steps == steps.distinct() && steps.none { it == WorkflowStep.TRANSCRIBE || it == WorkflowStep.ALIGN })
    }

    fun recipe(name: String) = WorkflowRecipe(UUID.randomUUID().toString(), name, steps, manual = true, language = target, assistant = true)
}

internal fun parseAssistant(raw: String): AssistantPlan {
    val value = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    return Json.decodeFromString<AssistantPlan>(value).also { it.validate() }
}

private suspend fun MainViewModel.missingItem(track: Track, field: String?): Boolean = when (field) {
    null -> true
    "METADATA" -> track.artist.isBlank() || track.album.isBlank()
    "COVER" -> covers.load(track, 96) == null
    "LYRICS", "CHINESE" -> {
        val lines = lyrics.load(track.id, library.grantedTreeDocument(track.id)).lines
        when {
            field == "LYRICS" -> lines.none { it.text.isNotBlank() }
            lines.isEmpty() || sourceLyricsTag(lines).substringBefore('-') == "zh" -> false
            else -> {
                val known = languages.equivalents(track.id, track.title, lines, TextLanguage.CHINESE,
                    rememberAlignment = false)
                lines.indices.any { lines[it].text.isNotBlank() && known[it].isBlank() }
            }
        }
    }
    else -> false
}

internal suspend fun MainViewModel.lookupAssistant(plan: AssistantPlan): List<Track> = withContext(Dispatchers.IO) {
    plan.validate()
    val graph = getApplication<Application>().sempliceGraph
    val local = library.selectionIds(TrackSelection(
        filter = if (plan.favorites) TrackFilter.FAVORITES else TrackFilter.ALL, query = plan.query))
    val ids = if (plan.recentDays == null) local else {
        val today = LocalDate.now().toEpochDay()
        val allowed = local.toHashSet()
        graph.db.listening().rankings(today - plan.recentDays + 1, "track", today).first()
            .map { it.groupKey }.filter { it in allowed }
    }
    val matches = mutableListOf<Track>()
    for (chunk in ids.chunked(300)) {
        ensureActive()
        val map = library.availableByIds(chunk)
        val tags = if (plan.language == null) emptyMap() else graph.db.languages().known(chunk).associateBy { it.trackId }
        for (id in chunk) {
            val song = map[id] ?: continue
            val tag = tags[id]
            if (plan.language != null && listOf(tag?.lyricTag, tag?.titleTag, tag?.extraTag, tag?.subTag)
                    .none { it?.substringBefore('-') == plan.language }) continue
            if (!missingItem(song, plan.missing)) continue
            matches += song
            if (matches.size >= plan.limit) return@withContext matches
        }
    }
    matches
}

internal suspend fun MainViewModel.saveAssistantPlaylist(plan: AssistantPlan, preview: List<Track>) {
    val name = requireNotNull(plan.playlist)
    check(plan.action == "PLAYLIST" && preview.isNotEmpty())
    plan.validate()
    val db = getApplication<Application>().sempliceGraph.db
    db.withTransaction {
        val ids = preview.map { it.id }
        val current = library.availableByIds(ids)
        check(current.size == ids.size && preview.all { current[it.id] == it })
        val target = library.createPlaylist(name)
        db.library().addPlaylistEntries(ids.mapIndexed { index, id -> PlaylistEntry(target, id, index) })
        changeJournal.playlist(target, name, ids)
    }
}
