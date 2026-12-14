package app.semplice.player.ai

import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags

internal enum class AiTask { LYRICS, COVER, METADATA }

internal sealed interface AiChange {
    data class Lyrics(val text: String) : AiChange
    data class Cover(val release: String) : AiChange
    data class Metadata(val tags: TrackTags, val releaseYear: Int? = null, val trackNumber: Int? = null) : AiChange
}
internal data class MusicCandidate(val tags: TrackTags, val duration: Long, val source: String,
    val change: AiChange, val version: String = "", val evidenceHosts: Set<String> = emptySet(),
    val releaseId: String? = null, val recordingId: String? = null,
    val year: Int? = (change as? AiChange.Metadata)?.releaseYear,
    val trackNumber: Int? = (change as? AiChange.Metadata)?.trackNumber,
    val region: String = "", val thumbnail: String? = null,
)

internal interface MusicLookup {
    suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate>
    suspend fun cover(release: String): ByteArray
    suspend fun thumbnail(release: String): ByteArray = cover(release)
}
