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
    private val models: ModelClient = ModelClient(),
    private val transcription: AudioTranscriptionSkill = AudioTranscriptionSkill(),
) {
    suspend fun test(profile: AiProfile) = enabledCall {
        models.answer(profile, "Connection check. Reply with OK.", "OK?")
        Unit
    }

    suspend fun suggest(track: Track, task: AiTask, profile: AiProfile): MusicCandidate? = enabledCall {
        val skill = when (task) {
            AiTask.METADATA -> MetadataLookupSkill
            AiTask.LYRICS -> LyricsLookupSkill
            AiTask.COVER -> CoverLookupSkill
        }
        skill.run(track, lookup) { instruction, prompt -> models.answer(profile, instruction, prompt) }
    }

    suspend fun cover(release: String) = enabledCall { lookup.cover(release) }

    suspend fun format(lines: List<LyricLine>): List<LyricLine> = enabledCall {
        val profile = profiles.active() ?: throw AiFailure(AiIssue.CONFIGURATION)
        LyricsFormattingSkill.run(lines) { instruction, prompt ->
            models.answer(profile, instruction, prompt, outputBudget = 8192)
        }
    }

    suspend fun transcribe(context: Context, track: Track): List<LyricLine> = enabledCall {
        val profile = profiles.audioProfile() ?: throw AiFailure(AiIssue.AUDIO_CONFIGURATION)
        transcription.run(context, track, profile)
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
