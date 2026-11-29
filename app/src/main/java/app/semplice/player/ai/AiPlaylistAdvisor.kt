package app.semplice.player.ai

/** The caller supplies only the candidate metadata the user has chosen to share with an advisor. */
data class TrackSummary(val id: String, val title: String, val artist: String, val album: String)

sealed interface AiPlaylistResult {
    data class Suggestions(val trackIds: List<String>) : AiPlaylistResult
    data object Unavailable : AiPlaylistResult
}

fun interface AiPlaylistAdvisor {
    suspend fun suggestPlaylist(prompt: String, candidates: List<TrackSummary>): AiPlaylistResult
}

object UnavailableAiPlaylistAdvisor : AiPlaylistAdvisor {
    override suspend fun suggestPlaylist(prompt: String, candidates: List<TrackSummary>) = AiPlaylistResult.Unavailable
}
