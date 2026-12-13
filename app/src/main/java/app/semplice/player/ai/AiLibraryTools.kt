package app.semplice.player.ai

import android.content.Context
import app.semplice.player.library.Track
import app.semplice.player.playback.LyricLine
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal class AiLibraryTools(
    val profiles: AiProfiles,
    private val lookup: MusicLookup = PublicMusicLookup(),
    private val models: ModelClient = ModelClient(meter = profiles.meter),
    private val transcription: AudioTranscriptionSkill = AudioTranscriptionSkill(meter = profiles.meter),
) {
    internal suspend fun assist(task: String, instruction: String, prompt: String, budget: Int = 1024): String = enabledCall {
        val kind = PromptKind.valueOf(task)
        val profile = profiles.forTask(task, profiles.active()) ?: throw AiFailure(AiIssue.CONFIGURATION)
        val snapshot = profiles.prompts.active()
        val system = if (task in snapshot.values) snapshot.text(kind) else instruction
        models.answer(profile, system, prompt, budget, task)
    }

    suspend fun test(profile: AiProfile) = enabledCall {
        models.answer(profile, profiles.prompts.active().text(PromptKind.TEST), "OK?")
        Unit
    }

    suspend fun suggest(track: Track, task: AiTask, profile: AiProfile): MusicCandidate? = enabledCall {
        val skill = when (task) {
            AiTask.METADATA -> MetadataLookupSkill
            AiTask.LYRICS -> LyricsLookupSkill
            AiTask.COVER -> CoverLookupSkill
        }
        skill.run(track, lookup) { _, prompt -> models.answer(requireNotNull(profiles.forTask(task.name, profile)), profiles.prompts.active().text(PromptKind.valueOf(task.name)), prompt, task = task.name) }
    }

    suspend fun choices(track: Track, task: AiTask, profile: AiProfile?): List<MusicCandidate> = enabledCall {
        val found = try { lookup.candidates(track, task) }
        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (failure: java.io.IOException) { if (profile == null || task == AiTask.LYRICS) throw failure else emptyList() }
        if (profile == null || reliableMatch(track, found) != null) return@enabledCall found
        val prompts = profiles.prompts.active()
        var pool = found
        if (task != AiTask.LYRICS) {
            val query = kotlinx.serialization.json.buildJsonObject {
                put("title", kotlinx.serialization.json.JsonPrimitive(track.title))
                put("artist", kotlinx.serialization.json.JsonPrimitive(track.artist))
                put("duration_ms", kotlinx.serialization.json.JsonPrimitive(track.durationMs))
            }
            val hint = try { models.searchRecording(requireNotNull(profiles.forTask("SEARCH", profile)), query.toString(), prompts) }
                catch (error: AiFailure) { if (found.isEmpty()) throw error else null }
            if (hint != null && hint != (track.title to track.artist)) {
                val more = try { lookup.candidates(track.copy(title = hint.first, artist = hint.second), task) }
                    catch (_: java.io.IOException) { emptyList() }
                pool = (found + more).distinctBy { it.source to it.tags }.sortedByDescending { recordingScore(track, it) }
            }
        }
        if (pool.size < 2 || reliableMatch(track, pool) != null) return@enabledCall pool
        val skill = when (task) {
            AiTask.METADATA -> MetadataLookupSkill
            AiTask.COVER -> CoverLookupSkill
            AiTask.LYRICS -> LyricsLookupSkill
        }
        // A model suggestion changes preview order only. Automatic commits still require an independently reliable match.
        val preferred = try {
            skill.select(track, pool) { _, prompt ->
                models.answer(requireNotNull(profiles.forTask(task.name, profile)), prompts.text(PromptKind.valueOf(task.name)), prompt, task = task.name)
            }
        } catch (_: AiFailure) { null }
        if (preferred == null) pool else pool.sortedByDescending { it.source == preferred.source && it.tags == preferred.tags }
    }

    internal suspend fun translateBatch(profile: AiProfile, target: String, prompt: String, isTitle: Boolean = false) =
        models.answer(profile, profiles.prompts.active().text(if (isTitle) PromptKind.TITLE else PromptKind.TRANSLATE, target), prompt, 8192, if (isTitle) "TITLE" else "TRANSLATE")

    suspend fun cover(release: String) = enabledCall { lookup.cover(release) }

    suspend fun format(lines: List<LyricLine>): List<LyricLine> = enabledCall {
        val profile = profiles.forTask("FORMAT", profiles.active()) ?: throw AiFailure(AiIssue.CONFIGURATION)
        LyricsFormattingSkill.run(lines, profiles.prompts.active()) { instruction, prompt ->
            models.answer(profile, instruction, prompt, outputBudget = 8192, task = "FORMAT")
        }
    }

    suspend fun testSpeech(context: Context, profile: AiProfile) = enabledCall { transcription.test(context, profile) }

    suspend fun transcribe(context: Context, track: Track, destination: String): List<LyricLine> = enabledCall {
        val profile = profiles.audioProfile() ?: throw AiFailure(AiIssue.AUDIO_CONFIGURATION)
        if (profile.audioDestination != destination) throw AiFailure(AiIssue.AUDIO_CONFIGURATION)
        transcription.run(context, track, profile, profiles.prompts.active().text(PromptKind.SPEECH))
    }

    internal suspend fun <T> enabledCall(block: suspend () -> T): T = coroutineScope {
        if (!profiles.enabled.value) throw AiFailure(AiIssue.DISABLED)
        val active = currentCoroutineContext()[Job] ?: error("No coroutine")
        val watch = launch {
            profiles.enabled.collect { if (!it) active.cancel() }
        }
        try { block() } finally { watch.cancel() }
    }
}
