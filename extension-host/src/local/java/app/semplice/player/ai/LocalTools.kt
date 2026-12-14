package app.semplice.player.ai

import android.content.Context
import app.semplice.player.ExtensionHost
import app.semplice.player.ExtensionStorage
import app.semplice.player.data.SettingsRepository
import app.semplice.player.library.Track
import app.semplice.player.playback.LyricLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

// Restored jobs and profiles stay on disk. Never start them in the local edition.
internal class WorkflowRunner(model: ExtensionHost, storage: ExtensionStorage, settings: SettingsRepository, scope: CoroutineScope) {
    var authorize: WorkflowAuthorization? = null
    fun visible(value: Boolean) = Unit
    fun pause() = Unit
}

private fun unavailable(): Nothing = throw AiFailure(AiIssue.DISABLED)

internal class PublicMusicLookup : MusicLookup {
    override suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate> = unavailable()
    override suspend fun cover(release: String): ByteArray = unavailable()
}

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

    suspend fun choices(track: Track, task: AiTask, profile: AiProfile?): List<MusicCandidate> =
        lookup.candidates(track, task)
    internal suspend fun translateBatch(profile: AiProfile, target: String, prompt: String, isTitle: Boolean = false) =
        models.answer(profile, profiles.prompts.active().text(if (isTitle) PromptKind.TITLE else PromptKind.TRANSLATE, target), prompt, 8192, if (isTitle) "TITLE" else "TRANSLATE")

    suspend fun thumbnail(release: String) = enabledCall { lookup.thumbnail(release) }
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
